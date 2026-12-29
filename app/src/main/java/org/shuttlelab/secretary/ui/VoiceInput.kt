package org.shuttlelab.secretary.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.voice.InvalidVoiceModel
import org.shuttlelab.secretary.voice.VoiceLanguage
import org.shuttlelab.secretary.voice.VoiceModels
import org.shuttlelab.secretary.voice.VoiceRecorder

private const val VOICE_LANGUAGE = "voice_language"
private val VoiceLanguage.label get() = if (this == VoiceLanguage.ZH) "中文" else "English"

/** 临时识别结果归聊天页持有，只有正常松手并得到定稿才写入草稿。
 * EN: The screen owns provisional results. Only a successful finish changes the draft.
 */
internal class VoiceInput(
    private val context: Context,
    private val scope: CoroutineScope,
    private val vm: SecretaryViewModel,
    private val onResult: (String) -> Unit,
) {
    val models = VoiceModels(context.filesDir)
    var language by mutableStateOf(
        VoiceLanguage.entries.find { it.name == Prefs.get(context, VOICE_LANGUAGE) }
            ?: if (Lang.current == "zh") VoiceLanguage.ZH else VoiceLanguage.EN
    )
        private set
    var choosing by mutableStateOf(false)
    var preview by mutableStateOf("")
        private set
    var cancelling by mutableStateOf(false)
    var finishing by mutableStateOf(false)
        private set
    private var recorder by mutableStateOf<VoiceRecorder?>(null)
    private var job: Job? = null
    val active get() = recorder != null
    val available get() = vm.screen == SecretaryViewModel.Screen.Chat && !vm.messagesOffline && vm.loggedIn

    fun choose(value: VoiceLanguage) {
        language = value
        Prefs.put(context, VOICE_LANGUAGE, value.name)
        choosing = false
    }

    fun hasPermission() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun permissionResult(granted: Boolean) {
        vm.showMessage(if (granted) Lang.t("Hold the mic to speak", "按住麦克风开始说话")
            else Lang.t("Allow microphone access in app settings to dictate.", "请在应用设置中允许使用麦克风后再试。"))
    }

    fun start(requestPermission: () -> Unit) {
        if (!available || active || choosing) return
        if (models.downloadSize(language) > 0) {
            choosing = true
            return
        }
        if (!hasPermission()) {
            requestPermission()
            return
        }
        val current = VoiceRecorder()
        recorder = current
        job = scope.launch {
            try {
                val text = current.stream(models, language, { preview = it }, { release() })
                if (!available || current !== recorder || !finishing) return@launch
                if (text.isBlank()) vm.showMessage(Lang.t("No speech detected. Try again.", "没有听清，请再试一次。"))
                else onResult(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: InvalidVoiceModel) {
                models.model(language).delete()
                models.detector.delete()
                vm.showMessage(Lang.t("Model unavailable. Tap the mic to download again.", "模型无法加载，请轻点麦克风重新下载。"))
            } catch (_: LinkageError) {
                vm.showMessage(Lang.t("Voice input is unavailable on this device.", "这台设备暂不支持语音输入。"))
            } catch (_: Exception) {
                vm.showMessage(Lang.t("Voice input failed. Check the microphone and try again.", "语音输入失败，请检查麦克风后重试。"))
            } finally {
                if (current === recorder) reset()
            }
        }
    }

    fun release() {
        if (!active || finishing) return
        if (cancelling) return cancel()
        finishing = true
        recorder?.release()
    }

    fun cancel() {
        recorder?.release()
        job?.cancel()
        reset()
    }

    private fun reset() {
        job = null
        recorder = null
        preview = ""
        finishing = false
        cancelling = false
    }
}

@Composable
internal fun rememberVoiceInput(vm: SecretaryViewModel, onResult: (String) -> Unit): VoiceInput {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val result by rememberUpdatedState(onResult)
    val voice = remember(vm) { VoiceInput(context, scope, vm) { result(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voice.cancel() }
    DisposableEffect(voice, voice.available) {
        if (!voice.available) voice.cancel()
        onDispose { voice.cancel() }
    }
    return voice
}

@Composable
internal fun VoiceStatus(voice: VoiceInput) {
    if (!voice.active) return
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(voice.finishing) {
        while (!voice.finishing && seconds < VoiceRecorder.MAX_SECONDS) {
            delay(1000)
            seconds++
        }
    }
    val message = when {
        voice.finishing -> Lang.t("Finishing…", "正在整理文字…")
        voice.cancelling -> Lang.t("Release to cancel", "松开取消")
        else -> Lang.t("Listening · Slide up to cancel", "正在聆听 · 上滑取消")
    }
    Text(
        "${voice.language.label}  ·  ${seconds}s   $message",
        color = if (voice.cancelling) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
internal fun VoiceButton(voice: VoiceInput, haptics: Haptics) {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), voice::permissionResult)
    val ask = { permission.launch(Manifest.permission.RECORD_AUDIO) }
    if (voice.choosing) LanguageDialog(voice, haptics, ask)
    val colors = MaterialTheme.colorScheme
    val enabled = voice.available
    val description = Lang.t("Voice input", "语音输入") + " · " + voice.language.label
    val options = Lang.t("Choose language", "选择识别语言")
    val dictate = Lang.t("Start dictation", "开始听写")
    val stop = Lang.t("Finish dictation", "结束听写")
    val cancel = Lang.t("Cancel dictation", "取消听写")
    val color = when {
        voice.cancelling -> colors.error
        voice.active -> colors.primary
        else -> colors.secondaryContainer
    }
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        voice.cancelling -> colors.onError
        voice.active -> colors.onPrimary
        else -> colors.onSecondaryContainer
    }
    Box(
        Modifier.padding(bottom = 4.dp).size(48.dp)
            .background(if (enabled) color else colors.onSurface.copy(alpha = 0.12f), CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (!enabled || voice.finishing) disabled()
                else if (voice.active) {
                    onClick(stop) { voice.release(); true }
                    customActions = listOf(CustomAccessibilityAction(cancel) { voice.cancel(); true })
                } else {
                    onClick(options) { voice.choosing = true; true }
                    onLongClick(dictate) { voice.start(ask); true }
                }
            }
            .pointerInput(voice, enabled, haptics) {
                if (!enabled) return@pointerInput
                // 按下后等 180 ms 区分轻点和听写。保持手势作用域，允许手指移出按钮。
                // EN: Distinguish a tap from dictation after 180 ms. Track the pointer outside the button.
                val threshold = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (voice.active) return@awaitEachGesture
                    val tapped = withTimeoutOrNull(180L) {
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            up.consume()
                            haptics.tap()
                            voice.choosing = true
                        }
                        true
                    }
                    if (tapped == true) return@awaitEachGesture
                    voice.start(ask)
                    if (!voice.active) return@awaitEachGesture
                    haptics.confirm()
                    var lifted = false
                    var dy = 0f
                    try {
                        while (voice.active && !voice.finishing) {
                            val event = awaitPointerEvent()
                            val change = event.changes.find { it.id == down.id } ?: break
                            if (change.isConsumed || event.changes.size > 1) break
                            dy += change.position.y - change.previousPosition.y
                            change.consume()
                            val cancelNow = dy <= -threshold
                            if (cancelNow != voice.cancelling) {
                                voice.cancelling = cancelNow
                                haptics.threshold()
                            }
                            if (!change.pressed) {
                                lifted = true
                                voice.release()
                                break
                            }
                        }
                    } finally {
                        if (!lifted && !voice.finishing) voice.cancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (voice.cancelling) Icons.Filled.Close else Icons.Filled.Mic, null, tint = ink)
        if (!voice.active) Text(
            if (voice.language == VoiceLanguage.ZH) "中" else "EN",
            modifier = Modifier.align(Alignment.BottomEnd).background(colors.surface, CircleShape).padding(horizontal = 3.dp),
            color = ink, fontSize = 10.sp, lineHeight = 14.sp,
        )
    }
}

@Composable
private fun LanguageDialog(voice: VoiceInput, haptics: Haptics, ask: () -> Unit) {
    var selected by remember { mutableStateOf(voice.language) }
    var progress by remember { mutableIntStateOf(-1) }
    var failed by remember { mutableStateOf(false) }
    val loading = progress >= 0
    val scope = rememberCoroutineScope()
    val dismiss = { voice.choosing = false }
    val size = remember(selected, failed) { voice.models.downloadSize(selected) }
    val amount = String.format(Locale.ROOT, "%.1f MiB", size / 1048576.0)
    fun enable() {
        voice.choose(selected)
        if (!voice.hasPermission()) ask() else voice.permissionResult(true)
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(Lang.t("Voice input", "语音输入")) },
        text = {
            Column {
                Text(Lang.t(
                    "Hold the mic to dictate. Slide up to cancel. Tap to switch languages.",
                    "按住麦克风说话，上滑取消。轻点麦克风可切换语言。",
                ))
                Column(Modifier.selectableGroup().padding(vertical = 8.dp)) {
                    VoiceLanguage.entries.forEach { language ->
                        Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = selected == language,
                                enabled = !loading,
                                role = Role.RadioButton,
                                onClick = haptics.selecting { selected = language; failed = false },
                            ).heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected == language, onClick = null, enabled = !loading)
                            Text(language.label)
                        }
                    }
                }
                when {
                    loading -> {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(Lang.t("Downloading model…", "正在下载模型…") + " $progress%")
                    }
                    failed -> Text(
                        Lang.t("Download failed. Check your connection and free space.", "下载失败，请检查网络和剩余空间。"),
                        color = MaterialTheme.colorScheme.error,
                    )
                    size > 0 -> Text(Lang.t("One-time download · $amount", "首次下载 · $amount"))
                    else -> Text(Lang.t("Model ready", "模型已就绪"))
                }
                Text(
                    Lang.t("Audio stays on this device. Review the text before sending.",
                        "语音仅在本机处理，确认文字后再发送。"),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            if (!loading) TextButton(onClick = haptics.clicking {
                if (size == 0) enable()
                else {
                    progress = 0
                    scope.launch {
                        try {
                            voice.models.download(selected) { value -> scope.launch { progress = value } }
                            enable()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed = true
                            progress = -1
                        }
                    }
                }
            }) {
                Text(when {
                    size == 0 -> Lang.t("Use language", "使用该语言")
                    failed -> Lang.t("Retry", "重试")
                    else -> Lang.t("Download", "下载并启用")
                })
            }
        },
        dismissButton = {
            TextButton(onClick = haptics.clicking(dismiss)) { Text(Lang.t("Cancel", "取消")) }
        },
    )
}
