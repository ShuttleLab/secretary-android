package org.shuttlelab.secretary.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.BuildConfig
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.push.NotificationHelper
import org.shuttlelab.secretary.push.ReminderAlarms
import org.shuttlelab.secretary.ui.theme.brandError
import org.shuttlelab.secretary.ui.theme.brandPrimary

/**
 * 设置页:外观、提醒、后台、账号、诊断。
 *
 * 每一组用一张 [SettingsCard] 包起来,而不是一长串按钮加分隔线 —— 之前所有控件挤在
 * 同一个平面上,视觉上分不出哪个开关属于哪件事。诊断区默认折叠:它是排查工具,不是
 * 日常设置,但排查国产 ROM 的通知问题时又必须能拿到,所以收起而不是删掉。
 *
 * EN: Settings — appearance, reminders, background, account, diagnostics. Each
 * group sits in a [SettingsCard] rather than one flat run of buttons and
 * dividers, which made it impossible to see which toggle belonged to what. The
 * diagnostics block is collapsed by default: it is a troubleshooting tool rather
 * than a daily setting, but it is indispensable when chasing notification
 * problems on Chinese ROMs — so it is tucked away, not removed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SecretaryViewModel = viewModel()) {
    val ctx = LocalContext.current
    val haptics = rememberHaptics(vm)
    // 原始句柄,只给"打开触感反馈"那一下用。rememberHaptics 捕获的是**当前**开关值,所以在开关刚被
    // 打开的那一帧它还是禁用状态,用它震不出来 —— 而那一下恰恰最该震:它让开关自己演示它控制的东西。
    // EN: the raw handle, used only for the moment haptics are switched ON. rememberHaptics captures
    // the CURRENT setting, so on the frame the switch flips it is still the disabled handle and would
    // stay silent — yet that is the one buzz most worth having, since it lets the control demonstrate
    // what it controls.
    val rawHaptics = LocalHapticFeedback.current

    // 默认(未设置)按开启显示:AUTO 状态下渠道被 ROM 静音时会自动补声,
    // 对用户来说就是"这个功能是开着的"。只有显式关掉才是 OFF。
    // EN: unset reads as on — in AUTO the fallback does fire when the ROM has
    // silenced the channel, which from the user's side means "this is enabled".
    var forceSound by rememberSaveable {
        mutableStateOf(Prefs.forceSoundMode(ctx) != Prefs.ForceSound.OFF)
    }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    // 诊断读数的重采样计数器。每次自增都会重新读一遍系统状态并打上新的采样时刻。
    // EN: a resample counter for the diagnostics readout; each bump re-reads the system state and
    // stamps a new sample time.
    var diagNonce by remember { mutableStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(Lang.t("Settings", "设置")) },
                navigationIcon = {
                    IconButton(onClick = haptics.clicking { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = Lang.t("Back", "返回"))
                    }
                },
            )
        },
    ) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- 外观 ----
            SettingsCard(Lang.t("Appearance & feedback", "外观与反馈")) {
                SettingRow(Lang.t("Language", "语言")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip(Lang.current == "en", haptics.selecting { Lang.set(ctx, "en") }, "English")
                        ChoiceChip(Lang.current == "zh", haptics.selecting { Lang.set(ctx, "zh") }, "中文")
                    }
                }
                // 动态取色只在 Android 12+ 可用。低版本上不显示这一行,而不是显示一个
                // 点了没反应的开关。
                // EN: dynamic colour exists only on Android 12+. Below that the row is absent
                // rather than present-but-inert.
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    ToggleRow(
                        title = Lang.t("Wallpaper colours", "壁纸取色"),
                        subtitle = Lang.t(
                            "Material You: derive the palette from your wallpaper. Off keeps the app's own colours, whose contrast is checked per shade — a wallpaper-derived palette can make informational labels share the brand hue.",
                            "Material You:按你的壁纸生成配色。关闭则使用应用自带配色 —— 后者每一档都验证过对比度,而壁纸配色可能让信息性标签与品牌色撞成同一色相。",
                        ),
                        checked = vm.useDynamicColor,
                        onCheckedChange = {
                            haptics.toggle(it)
                            vm.setDynamicColor(it)
                        },
                    )
                }
                // 触感反馈开关。放在这一组是因为它和语言/主题一样是"App 给人的感觉"这类偏好,
                // 而不是提醒或后台那种功能配置。
                // EN: the haptics switch belongs in this group because, like language and theme, it is
                // a preference about how the app feels rather than functional configuration.
                ToggleRow(
                    title = Lang.t("Haptic feedback", "触感反馈"),
                    subtitle = Lang.t(
                        "A short vibration on taps, tab switches and actions, graded by weight: lightest for a tap, lighter still for switching tabs, heavier for a delete. Your system-wide touch-feedback setting still overrides this.",
                        "点击、切换页签和各种操作时轻震一下,轻重分级:普通点击最轻,切换页签更轻,删除明显更重。系统的「触感反馈」总开关仍然优先于此。",
                    ),
                    checked = vm.hapticsEnabled,
                    onCheckedChange = {
                        // 先设置再反馈:这样打开的那一下能立刻震,而关闭的那一下不震 —— 开关自己
                        // 就演示了它控制的东西。
                        // EN: set first, then buzz — so switching it on vibrates immediately while
                        // switching it off does not. The control demonstrates what it controls.
                        vm.setHaptics(it)
                        if (it) rawHaptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                    },
                )
                SettingRow(Lang.t("Theme", "主题")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "system" to Lang.t("System", "跟随系统"),
                            "light" to Lang.t("Light", "浅色"),
                            "dark" to Lang.t("Dark", "深色"),
                        ).forEach { (k, label) ->
                            ChoiceChip(vm.themePref == k, haptics.selecting { vm.setTheme(k) }, label)
                        }
                    }
                }
            }

            // ---- 提醒 ----
            SettingsCard(Lang.t("Reminders", "提醒")) {
                ToggleRow(
                    title = Lang.t("Force sound & vibration", "强制提示音 + 震动"),
                    subtitle = Lang.t(
                        "On by default. When a ROM has cleared the channel's sound, the app plays it itself. Inert on a healthy channel, and it never overrides a channel you silenced yourself unless you switch this on explicitly.",
                        "默认开启。渠道的声音被 ROM 清空时,由 App 自己播放。渠道正常时它什么也不做;你自己把渠道设成静默的话它也不会越过你 —— 除非你手动把这个开关打开。",
                    ),
                    checked = forceSound,
                    onCheckedChange = {
                        haptics.toggle(it)
                        forceSound = it
                        Prefs.setForceSound(ctx, it)
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = haptics.clicking { openReminderChannelSettings(ctx) },
                        modifier = Modifier.weight(1f),
                    ) { Text(Lang.t("Sound settings", "铃声设置")) }
                    Button(
                        onClick = haptics.clicking {
                            NotificationHelper.showReminder(
                                ctx,
                                text = Lang.t(
                                    "Test reminder — if this is silent, sound is blocked outside the app.",
                                    "测试提醒 —— 如果这条没声音,说明声音是在 App 之外被挡住的。",
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(Lang.t("Test", "测试提醒")) }
                }
                ChannelHint(ctx, forceSound) {
                    forceSound = true
                    Prefs.put(ctx, Prefs.KEY_FORCE_SOUND, "1")
                }
            }

            // ---- 后台运行 ----
            SettingsCard(Lang.t("Background", "后台运行")) {
                Text(
                    Lang.t(
                        "Reminders ring from a system alarm, so the app does NOT need to stay running — it only needs to be startable. Chinese ROMs block that by default.",
                        "提醒由系统闹钟触发,所以 App 不需要一直运行,只需要「能被系统启动」。国产 ROM 默认会禁止这一点。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = haptics.clicking { requestBatteryWhitelist(ctx, vm) }, modifier = Modifier.fillMaxWidth()) {
                    Text(Lang.t("Battery whitelist", "电池优化白名单"))
                }
                OutlinedButton(onClick = haptics.clicking { openAutoStartSettings(ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Text(Lang.t("Auto-start settings", "自启动 / 后台权限"))
                }
                TextButton(onClick = haptics.clicking { vm.openSetup() }, modifier = Modifier.fillMaxWidth()) {
                    Text(Lang.t("Run the setup walkthrough again", "重新运行权限引导"))
                }
            }

            // ---- 账号 ----
            // 只留一个入口。账号相关的东西(身份、渠道、退出、删号)原来是设置页里两张
            // 相邻却互不相关的卡片,加起来比这一页其余所有设置都长 —— 它们本身就该是一页,
            // 不是设置里的一段。
            // EN: one entry point. Everything account-shaped (identity, channels, log
            // out, deletion) used to be two adjacent-but-unrelated cards here, together
            // longer than every actual setting on this page — that is a page of its own,
            // not a section of Settings.
            if (vm.loggedIn) {
                SettingsCard(Lang.t("Account", "账号")) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(onClick = haptics.clicking { vm.openAccount() })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("@${vm.username.ifBlank { "?" }}", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                Lang.t("Channels, log out, delete account", "通知渠道、退出登录、删除账号"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ---- 诊断(默认折叠) ----
            SettingsCard(
                title = Lang.t("Diagnostics", "诊断"),
                trailing = {
                    IconButton(onClick = haptics.clicking { showDiagnostics = !showDiagnostics }) {
                        Icon(
                            if (showDiagnostics) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = Lang.t("Toggle", "展开/收起"),
                        )
                    }
                },
            ) {
                AnimatedVisibility(visible = showDiagnostics) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // 读数是一次**采样**,不是实时值 —— 所以必须带上采样时刻,并且能手动重采。
                        //
                        // diagnosticsText 读的东西(SharedPreferences、NotificationManager、
                        // AlarmManager)全都**不是** Compose state,Compose 没有任何理由在它们变化时
                        // 重组。于是展开面板之后,即使闹钟响了、推送到了,再看一眼很可能还是展开那一刻
                        // 的旧值,而界面上没有任何东西表明这一点。排查提醒问题时,一份不知道是什么时候
                        // 读的读数会直接把结论带偏 —— 这一整轮排查里已经被"说得比代码能证明的更多"的
                        // 读数坑过两次了(闹钟计数、推送时间戳),不能再加上第三种"读数是旧的"。
                        //
                        // 用 remember(key) 而不是每次重组都重算:一份带着明确时刻的稳定快照,比一份
                        // 时刻不明、可能随任意重组变化的值更有用。
                        //
                        // EN: the readout is a SAMPLE, not a live value — so it must carry the moment it
                        // was taken and be resampleable on demand. Everything diagnosticsText reads
                        // (SharedPreferences, NotificationManager, AlarmManager) is NOT Compose state, so
                        // Compose has no reason to recompose when any of it changes. After expanding the
                        // panel, an alarm can fire and a push can arrive while the text still shows the
                        // values from the moment it opened, with nothing on screen saying so. When
                        // chasing a delivery problem, a readout of unknown age sends the conclusion the
                        // wrong way — this investigation has already been misled twice by readouts
                        // claiming more than the code could prove (the alarm count, the push stamp), and
                        // "the numbers are stale" must not become the third.
                        // remember(key) rather than recomputing every recomposition: a stable snapshot
                        // with a known timestamp beats a value of unknown age that may shift on any
                        // unrelated recomposition.
                        val sampledAt = remember(diagNonce, showDiagnostics) {
                            java.time.LocalTime.now()
                                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
                        }
                        val diagText = remember(diagNonce, showDiagnostics) { diagnosticsText(ctx, vm) }
                        val stamped = Lang.t("Sampled at ", "读数时刻 ") + sampledAt + "\n" + diagText
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                Lang.t("Sampled at ", "读数时刻 ") + sampledAt,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.weight(1f),
                            )
                            // 重采样。读数不是实时的,所以这个按钮不是"多余的刷新",而是唯一能拿到
                            // 当前状态的办法。
                            // EN: resample. The readout is not live, so this is not a redundant refresh
                            // button — it is the only way to obtain the current state.
                            TextButton(onClick = haptics.clicking { diagNonce += 1 }) {
                                Text(Lang.t("Resample", "重新读取"))
                            }
                        }
                        Text(
                            diagText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // 一个自检按钮,而不是三个。两条通道**必须一起测**:单独测其中一条,
                        // 得到的结论永远是半个 —— 闹钟响了不代表推送通了,推送到了不代表
                        // 离线时也会响。合成一次之后,用户只需要做一个动作、看一次结果。
                        // (原先第三个按钮「重新登记推送 token」已删:onResume 每次回到前台
                        // 都会做这件事,那个按钮什么也没多做。)
                        // EN: one self-check instead of three. Both paths have to be exercised
                        // together: testing either alone yields half an answer — an alarm firing
                        // says nothing about push, and push arriving says nothing about whether
                        // anything rings offline. One action, one result. (The former third
                        // button, "re-register push token", is gone: onResume does exactly that
                        // on every return to the foreground, so it added nothing.)
                        OutlinedButton(
                            onClick = haptics.clicking {
                                ReminderAlarms.scheduleSelfTest(ctx, 30)
                                vm.sendTestPush()
                                vm.showMessage(
                                    Lang.t(
                                        "Push sent, alarm armed for 30s — lock the screen and wait. Both should arrive.",
                                        "推送已发出,闹钟已挂在 30 秒后 —— 请锁屏等待,两者都该到。",
                                    ),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(Lang.t("Run self-check", "运行自检")) }
                        // 复制读数,比让用户逐行念给别人听要实际得多。
                        // 「重新登记推送 token」按钮已删除:MainActivity.onResume 每次回到
                        // 前台都会调 PushRegistrar.registerOnStart —— 那个按钮做的事,用户
                        // 把 App 切走再切回来就已经发生了。
                        // EN: copy the readout — far more practical than having someone read
                        // it out line by line. The "re-register push token" button is gone:
                        // MainActivity.onResume calls PushRegistrar.registerOnStart on every
                        // return to the foreground, so what that button did already happens
                        // by switching away from the app and back.
                        TextButton(
                            onClick = {
                                // 复制的是屏幕上那一份(含读数时刻),不是重新读一遍 —— 否则粘出来的
                                // 内容和用户看到的可能不是同一次采样。
                                // EN: copies what is ON SCREEN (timestamp included) rather than
                                // resampling, or the pasted text could be a different sample from the
                                // one the user was looking at.
                                copyToClipboard(ctx, stamped)
                                haptics.confirm()
                                vm.showMessage(Lang.t("Diagnostics copied", "诊断信息已复制"))
                            },
                        ) { Text(Lang.t("Copy diagnostics", "复制诊断信息")) }
                        Text(
                            Lang.t(
                                "The local alarm is the primary path and works offline. Push is the fallback. If the alarm test fails, the ROM is suppressing the app — see Background above.",
                                "本地闹钟是主通道,离线也能工作;推送只是兜底。如果闹钟自检失败,说明 ROM 在压制本应用 —— 见上面的「后台运行」。",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ---- 关于 ----
            SettingsCard(Lang.t("About", "关于")) {
                Text("Secretary v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
                Text(
                    Lang.t("Server", "服务器") + ": ${vm.baseUrl}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    Lang.t(
                        "Your todo, reminder & journal assistant.",
                        "你的待办、提醒、日志助手。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 隐私政策必须在应用内可达(不只是商店页面上有链接)。
                // EN: the privacy policy has to be reachable from inside the app, not
                // just linked on the store listing.
                TextButton(onClick = haptics.clicking { openExternalUrl(ctx, vm.baseUrl + "/privacy") }) {
                    Text(Lang.t("Privacy policy", "隐私政策"))
                }
            }
        }
    }
}

/**
 * 选择型 chip。
 *
 * 选中时带一个勾号 —— 这是 M3 对 FilterChip 的既定表达,而这里它不是装饰,是**唯一可靠的**信号:
 * 这些 chip 坐在 surfaceVariant 的淡紫卡片上,而任何浅紫填充与那张卡片的对比度都到不了 3:1
 * (实测选中填充曾经是 1.01:1,和卡片肉眼无法区分)。填充和描边只能表达"层次",勾号表达"状态",
 * 而且它与配色、与用户是否开了壁纸取色都无关。
 *
 * 描边同时保留在选中态上。M3 默认在选中时去掉描边,那个默认假设填充与背景有足够反差 —— 在这张
 * 卡片上不成立,去掉描边会让选中的 chip 比未选中的更弱。
 *
 * EN: a selection chip. Selected state carries a check mark — M3's established treatment for
 * FilterChip, and here it is not decoration but the only dependable signal: these chips sit on a
 * light-violet surfaceVariant card, and no light violet fill reaches 3:1 against it (the selected
 * fill measured 1.01:1, indistinguishable by eye). Fill and border can express a step; the check
 * expresses state, and it holds regardless of palette or whether the user enabled wallpaper colours.
 *
 * The border is also kept when selected. M3 drops it on selection, a default that assumes the fill
 * contrasts with the background — untrue on this card, where dropping it made the selected chip
 * weaker than the unselected one.
 */
@Composable
private fun ChoiceChip(selected: Boolean, onClick: () -> Unit, label: String) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        } else {
            null
        },
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline,
            selectedBorderColor = MaterialTheme.colorScheme.primary,
            selectedBorderWidth = 1.dp,
        ),
    )
}

/** 分组卡片:标题 + 内容,统一圆角与内距。 */
@Composable
private fun SettingsCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScopeAlias.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = brandPrimary(),
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
            }
            content()
        }
    }
}

// Compose 的 ColumnScope 在这里只是为了让 content 能直接排布子项。
private typealias ColumnScopeAlias = androidx.compose.foundation.layout.ColumnScope

/** 一行"标签 + 控件"。 */
@Composable
private fun SettingRow(label: String, control: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        control()
    }
}

/** 带说明文字的开关行。 */
@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 渠道状态提示。区分两种静音,修法完全不同:
 *  - importance 被降级 → 用户/ROM 把这个渠道设成了"静默通知",系统页面能改回来
 *  - importance 正常但 sound 为空 → 我们建渠道时明确设过铃声,AOSP 造不出这种组合,
 *    是 ROM 的应用级铃声总开关写穿进来清空的。渠道声音创建后锁死,代码改不回来,
 *    换新渠道 ID 也没用(那个开关还关着)。唯一的 App 侧出路是自己播铃声。
 */
@Composable
private fun ChannelHint(ctx: Context, forceSound: Boolean, enableForceSound: () -> Unit) {
    if (!NotificationHelper.reminderChannelSilent(ctx)) {
        Text(
            Lang.t(
                "Channel looks healthy. If the test was still silent, your ROM has app-level switches above it — turn on Sound, Vibration and Banner on the system page.",
                "渠道本身正常。如果测试仍然没声音,说明 ROM 在渠道之上还有一层应用级开关 —— 请在系统页面打开「铃声」「振动」「横幅」。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val importance = NotificationHelper.reminderChannelImportance(ctx)
    Text(
        if (importance != null && importance >= 4) {
            Lang.t(
                "⚠ Priority is fine but the sound was cleared by the system — that's your ROM's app-level sound switch, which no app can set. Turn on Sound and Vibration on the system page, or use Force sound.",
                "⚠ 优先级正常,但声音被系统清空了 —— 这是 ROM 的应用级铃声总开关,任何 App 都无权修改。请到系统页面打开「铃声」和「振动」,或者用「强制提示音」。",
            )
        } else {
            Lang.t(
                "⚠ This channel was downgraded to silent. Open the system page and set it back to make a sound.",
                "⚠ 该渠道被降级为静默通知。请到系统页面把它改回有声。",
            )
        },
        style = MaterialTheme.typography.bodySmall,
        color = brandError(),
    )
    if (!forceSound) {
        Button(onClick = enableForceSound, modifier = Modifier.fillMaxWidth()) {
            Text(Lang.t("Turn on Force sound", "开启强制提示音"))
        }
    }
}

/**
 * 诊断读数。提醒不响时要先分清是"没送达"还是"送达了没响",靠猜很慢;这里把决定性
 * 的几个状态直接摆出来。
 * EN: diagnostics. When a reminder doesn't fire, the job is to separate "never
 * delivered" from "delivered but silent"; guessing is slow, so the decisive
 * states are shown directly.
 */
private fun diagnosticsText(ctx: Context, vm: SecretaryViewModel): String = buildString {
    val ch = NotificationHelper.reminderChannelImportance(ctx)
    appendLine(
        Lang.t("Reminders channel: ", "提醒渠道:") + when (ch) {
            null -> Lang.t("NOT CREATED", "未创建")
            else -> "importance=$ch" +
                if (NotificationHelper.reminderChannelHasSound(ctx)) " +sound" else " (no sound)"
        },
    )
    appendLine(
        Lang.t("Exact alarms: ", "精确闹钟:") +
            if (ReminderAlarms.canScheduleExact(ctx)) Lang.t("allowed", "已允许") else Lang.t("DENIED", "被禁止"),
    )
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    appendLine(
        Lang.t("Battery whitelist: ", "电池白名单:") +
            if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                Lang.t("exempt", "已豁免")
            } else {
                Lang.t("NOT exempt — the ROM may freeze alarms and push", "未豁免 —— ROM 可能冻结闹钟与推送")
            },
    )
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    appendLine(
        Lang.t("Ringer mode: ", "响铃模式:") + when (am.ringerMode) {
            android.media.AudioManager.RINGER_MODE_SILENT ->
                Lang.t("SILENT — nothing will sound", "静音 —— 任何通知都不会响")
            android.media.AudioManager.RINGER_MODE_VIBRATE -> Lang.t("vibrate only", "仅震动")
            else -> Lang.t("normal", "正常")
        },
    )
    // 两个数字都要给,而且要能对不上。左边是我们自己的快照("打算挂几个"),右边是系统里还实际存在
    // 几个。它们分叉就说明有外力把闹钟清掉了 —— 某些国产 ROM 在用户从任务列表划掉应用时会这么做,
    // 而快照原封不动。只显示快照那一个数,这种情况会表现成"明明挂着却不响",把排查带偏。
    // EN: both numbers, and they must be allowed to disagree. The left is our own snapshot ("how many
    // we intended"), the right is how many still exist in the system. A divergence means something
    // external cleared the alarms — which some Chinese ROMs do when the app is swiped out of recents,
    // leaving the snapshot untouched. Showing only the snapshot number presents that as "armed but
    // silent" and sends the investigation the wrong way.
    val n = ReminderAlarms.scheduledCount(ctx)
    val live = ReminderAlarms.armedInSystem(ctx)
    append(Lang.t("Local alarms armed: ", "已挂本地闹钟:") + n)
    append(Lang.t("  (alive in system: ", "(系统中仍存在:") + live + ")")
    if (live < n) {
        append(
            Lang.t(
                "  ← MISMATCH: something cleared them",
                " ← 不一致:有外力把闹钟清掉了",
            ),
        )
    }
    val next = ReminderAlarms.nextFireAt(ctx)
    if (next.isNotBlank()) append("  →  " + Times.format(next, vm.timezone))
    appendLine()
    appendLine(
        Lang.t("Push registration: ", "推送注册:") +
            Prefs.get(ctx, Prefs.KEY_PUSH_STATUS).ifBlank { Lang.t("never attempted", "尚未尝试") },
    )
    // 这两行是整段诊断里最关键的:它们把"没送到"和"送到了没弹出"分开。
    // EN: the two most decisive lines here — they separate "never delivered" from
    // "delivered but not shown".
    // 措辞必须限定在"App 处理过的推送"上。
    //
    // 这个时间戳只有 MessagingService.onMessageReceived 会写,而服务端发的是 hybrid 消息:App 在
    // 后台时,notification 块由**系统**直接渲染,onMessageReceived 根本不会被调用。所以"从未"只能
    // 说明"我们没有亲手处理过任何一条推送",它**不能**说明 FCM 没到过这台设备。
    //
    // 原来的措辞就是那句更强的断言("FCM 没有到达过本机"),而它在一次真实排查里直接把结论带偏了:
    // 那条准点到达、由系统渲染的兜底推送被当成了"FCM 全程没到",于是通知的来源被误判成了另一个渠道。
    // 诊断说出代码无法证明的话,比诊断什么都不说更坏。
    //
    // EN: the wording has to stay limited to pushes THE APP HANDLED. This stamp is only written by
    // MessagingService.onMessageReceived, and the server sends hybrid messages: while the app is
    // backgrounded the notification block is rendered by the SYSTEM and onMessageReceived is never
    // called. So "never" only means "we have never handled one ourselves" — it cannot mean FCM has not
    // reached this device. The old wording made exactly that stronger claim, and in a real
    // investigation it sent the conclusion the wrong way: a fallback push that arrived on time and was
    // rendered by the system got read as "FCM never arrived", and the notification's source was
    // misattributed to another channel. A diagnostic asserting what the code cannot prove is worse than
    // one that says nothing.
    appendLine(
        Lang.t("Last push handled BY THE APP: ", "最近由 App 处理的推送:") +
            Prefs.get(ctx, Prefs.KEY_LAST_PUSH_RECV).ifBlank {
                Lang.t("never", "从未")
            },
    )
    appendLine(
        Lang.t(
            "  (a backgrounded app never handles one — the system renders it. Not proof FCM is absent.)",
            "(App 在后台时这一条永远为空 —— 那条通知由系统渲染,不经过 App。不能据此判断 FCM 没到)",
        ),
    )
    append(
        Lang.t("Last alarm FIRED: ", "最近闹钟触发:") +
            Prefs.get(ctx, Prefs.KEY_LAST_ALARM_FIRED).ifBlank {
                Lang.t("never", "从未")
            },
    )
}

/**
 * 跳到厂商的自启动/后台权限页。
 *
 * 这三个开关(自启动、关联启动、允许后台行为)是国产 ROM 上提醒能不能到达的前提,
 * 但埋得很深、各家路径还不一样,用户几乎不可能自己找到。没有公共 API,只能按厂商
 * 试一串私有 Intent,全失败时退到应用详情页。
 *
 * EN: jump to the OEM auto-start / background-permission page. Those switches
 * gate whether reminders arrive at all on Chinese ROMs, yet they are buried and
 * differ per vendor, so users essentially cannot find them. There is no public
 * API — try a list of vendor-private intents and fall back to app details.
 */
internal fun openAutoStartSettings(ctx: Context) {
    val candidates = listOf(
        // OPPO / OnePlus / realme (ColorOS)
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        // Xiaomi (MIUI / HyperOS)
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        // Huawei / Honor
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupNormalAppListActivity",
        // vivo (OriginOS / Funtouch)
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        // Samsung
        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
    )
    for ((pkg, cls) in candidates) {
        try {
            ctx.startActivity(
                Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        } catch (_: Exception) {
        }
    }
    // 没有匹配的厂商页面:退到应用详情页,用户从那里还能找到电池与通知设置。
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")),
        )
    } catch (_: Exception) {
    }
}

/**
 * 打开系统里「提醒」渠道的设置页。渠道被 ROM 或用户静音后,App 端已无计可施
 * (声音/震动创建即锁死,删除重建会复活旧设置),只能把用户送过去手动开。
 */
private fun openReminderChannelSettings(ctx: Context) {
    val channelExists = (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
        .getNotificationChannel(NotificationHelper.CHANNEL_ID) != null
    val intents = buildList {
        if (channelExists) {
            add(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, NotificationHelper.CHANNEL_ID),
            )
        }
        add(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
        )
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
    }
    // 用 try/catch 而不是 resolveActivity:Android 11+ 的软件包可见性限制会让
    // resolveActivity 对系统设置页返回 null,导致全被跳过、点了没反应。
    for (i in intents) {
        try {
            ctx.startActivity(i)
            return
        } catch (_: Exception) {
        }
    }
}

/**
 * 打开系统的「闹钟和提醒」授权页(Android 12+)。精确闹钟权限被撤销时,提醒会退化成
 * 不精确闹钟,可能迟到几分钟到几小时。
 * EN: open the system "Alarms & reminders" page (Android 12+). Without the exact
 * alarm permission reminders degrade to inexact alarms and can run late.
 */
internal fun openExactAlarmSettings(ctx: Context) {
    val intents = listOf(
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")),
    )
    for (i in intents) {
        try {
            ctx.startActivity(i)
            return
        } catch (_: Exception) {
        }
    }
}

/** 用系统浏览器打开一个链接。 */
internal fun openExternalUrl(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
    }
}

// requestBatteryWhitelist 引导系统白名单;已豁免或无法弹窗时给出明确提示。
internal fun requestBatteryWhitelist(ctx: Context, vm: SecretaryViewModel) {
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
        vm.showMessage(Lang.t("Already whitelisted", "已在电池白名单中"))
        return
    }
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${ctx.packageName}"),
    )
    try {
        ctx.startActivity(intent)
    } catch (_: Exception) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
        }
    }
}
