package org.shuttlelab.secretary.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object TinyAsr {
    init { System.loadLibrary("secretary_voice") }

    external fun open(asr: String, detector: String, chinese: Boolean): Long
    external fun decode(handle: Long, audio: ShortArray?): ByteArray?
    external fun close(handle: Long)
}

internal class InvalidVoiceModel : Exception()

/** 每次按住新建一次。录音与加载、识别并行，避免冷启动时漏掉开头。
 * EN: One per hold. Capture concurrently with model loading and decoding so the first words survive cold starts.
 */
internal class VoiceRecorder {
    private val released = AtomicBoolean(false)

    fun release() = released.set(true)

    suspend fun stream(
        models: VoiceModels,
        language: VoiceLanguage,
        onPreview: (String) -> Unit,
        onLimit: () -> Unit,
    ): String = withContext(Dispatchers.Default) {
        // 即使推理跟不上，也至多缓存 60 秒 PCM（约 1.9 MB），不往磁盘写音频。
        // EN: Buffer at most 60 seconds of PCM (~1.9 MB) if decoding falls behind. No audio files.
        val frames = Channel<ShortArray>(MAX_SECONDS * RATE / FRAME)
        launch(Dispatchers.IO) {
            try {
                record(frames)
                if (!released.get()) withContext(Dispatchers.Main.immediate) { onLimit() }
            } finally {
                frames.close()
            }
        }

        val handle = TinyAsr.open(models.model(language).path, models.detector.path, language == VoiceLanguage.ZH)
        if (handle == 0L) throw InvalidVoiceModel()
        try {
            val transcript = Transcript()
            var last = ""
            for (frame in frames) {
                ensureActive()
                val events = checkNotNull(TinyAsr.decode(handle, frame))
                if (events.size <= 2) continue
                val text = transcript.apply(events.decodeToString())
                if (text != last) {
                    last = text
                    withContext(Dispatchers.Main.immediate) { onPreview(text) }
                }
            }
            ensureActive()
            transcript.apply(checkNotNull(TinyAsr.decode(handle, null)).decodeToString(), finished = true)
        } finally {
            TinyAsr.close(handle)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(frames: Channel<ShortArray>) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(RATE, channel, format)
        check(min > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, channel, format, maxOf(min, RATE))
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED)
            if (released.get()) return
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var remaining = RATE * MAX_SECONDS
            while (!released.get() && remaining > 0) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val pcm = ShortArray(minOf(FRAME, remaining))
                val count = mic.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                check(count > 0)
                remaining -= count
                frames.send(if (count == pcm.size) pcm else pcm.copyOf(count))
            }
        } finally {
            mic.release()
        }
    }

    companion object {
        const val MAX_SECONDS = 60
        private const val RATE = 16000
        private const val FRAME = 800
    }
}
