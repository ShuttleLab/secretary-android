package org.shuttlelab.secretary.voice

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.toByteString

internal data class ModelFile(val name: String, val bytes: Int, val compressed: Int, val sha256: String) {
    fun path(dir: File) = File(dir, name)
    fun present(dir: File) = path(dir).length() == bytes.toLong()

    // 仅发布校验过的完整文件。取消或断网时原有模型不受影响。
    // EN: Publish verified files atomically. Cancellation and network errors leave installed models intact.
    fun install(dir: File, source: InputStream, progress: (Int) -> Unit) {
        dir.mkdirs()
        val temp = File.createTempFile(name, ".part", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0
            GZIPInputStream(source, 65536).use { gzip ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = gzip.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > bytes) throw IOException("Oversized voice model")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        progress(total)
                    }
                }
            }
            if (total != bytes || digest.digest().toByteString().hex() != sha256 || !temp.renameTo(path(dir))) {
                throw IOException("Voice model verification or installation failed")
            }
        } finally {
            temp.delete()
        }
    }
}

internal enum class VoiceLanguage(val model: ModelFile) {
    ZH(ModelFile("zh.tzf", 49852403, 37248441, "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd")),
    EN(ModelFile("en-ru-uk.tzf", 38257705, 33400935, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69")),
}

internal class VoiceModels(files: File) {
    private val dir = File(files, "voice/8bdecc4")
    private val vad = ModelFile("silero_vad.onnx", 2204103, 1936861, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")
    val detector get() = vad.path(dir)
    fun model(language: VoiceLanguage) = language.model.path(dir)
    private fun missing(language: VoiceLanguage) = listOf(vad, language.model).filterNot { it.present(dir) }
    fun downloadSize(language: VoiceLanguage) = missing(language).sumOf { it.compressed }

    suspend fun download(language: VoiceLanguage, progress: (Int) -> Unit) {
        val files = missing(language)
        val total = files.sumOf { it.bytes }
        var completed = 0
        for (file in files) {
            var last = -1
            for ((i, base) in sources.withIndex()) {
                try {
                    downloadFile(file, base) { n ->
                        val percent = (completed + n) * 100L / total
                        if (percent.toInt() != last) {
                            last = percent.toInt()
                            progress(last)
                        }
                    }
                    break
                } catch (e: IOException) {
                    if (i == sources.lastIndex) throw e
                }
            }
            completed += file.bytes
        }
    }

    private suspend fun downloadFile(file: ModelFile, base: String, progress: (Int) -> Unit) =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url("$base/${file.name}.gz").header("Accept-Encoding", "identity").build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                            file.install(dir, it.body!!.byteStream()) { bytes ->
                                if (!continuation.isActive) throw IOException("Cancelled")
                                progress(bytes)
                            }
                        }
                        continuation.resume(Unit)
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }

    private companion object {
        val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        val sources = listOf(
            "https://raw.githubusercontent.com/dkaraush/tinyasr/8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0/models",
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/fd84d0d9d53869464859e521b7e783ddae89f056/models",
        )
    }
}
