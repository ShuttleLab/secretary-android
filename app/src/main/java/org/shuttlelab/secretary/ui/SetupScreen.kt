package org.shuttlelab.secretary.ui

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.push.ReminderAlarms
import org.shuttlelab.secretary.ui.theme.brandError
import org.shuttlelab.secretary.ui.theme.brandPrimary

/**
 * 首次启动的权限引导。
 *
 * 为什么需要:在国产 ROM 上,提醒能不能到达取决于三个默认关闭、埋得很深、各家路径
 * 还不一样的开关(自启动、关联启动、允许后台行为)。实测在一台 ColorOS 设备上,三个
 * 开关全关时提醒完全不到 —— 而且不是"迟到",是彻底静默,直到用户手动打开 App 才
 * 一起涌出来。用户不可能自己找到这些设置,更不可能知道它们和提醒有关。
 *
 * 这一页把它们摊开、给出直达入口,并且**每一项都显示当前状态**,让用户知道还差什么。
 * 已完成的项打勾,没完成的给按钮。
 *
 * EN: first-run permission onboarding. On Chinese ROMs whether a reminder ever
 * arrives depends on three switches that default to off, are buried, and live in
 * different places per vendor (auto-start, associated start, allow background).
 * Measured on a ColorOS handset: with all three off, reminders never arrived at
 * all — not late, silent, until the app was opened and they all landed at once.
 * Users cannot find these settings, let alone connect them to reminders. This
 * page lays them out with direct entry points and shows the current state of each
 * so it's clear what is still missing.
 */
@Composable
fun SetupScreen(vm: SecretaryViewModel = viewModel()) {
    val ctx = LocalContext.current
    val haptics = rememberHaptics(vm)
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    val batteryOk = pm.isIgnoringBatteryOptimizations(ctx.packageName)
    val alarmsOk = ReminderAlarms.canScheduleExact(ctx)

    Column(
        Modifier
            .fillMaxSize()
            // 这一页没有 Scaffold(它是一整页引导,没有顶栏/底栏),所以系统栏内边距要自己加。
            // edge-to-edge 下不加就是标题被状态栏压住、最后一个按钮被导航条盖住。
            // EN: this page has no Scaffold (it is one full-page walkthrough with no top or
            // bottom bar), so the system-bar insets have to be applied by hand. Under
            // edge-to-edge, without them the heading sits under the status bar and the last
            // button under the navigation bar.
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            Lang.t("Make reminders reliable", "让提醒可靠送达"),
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            Lang.t(
                "Reminders ring from a system alarm, so this app does NOT need to stay running. But it does need permission to be started by the system — which most Chinese ROMs block by default.",
                "提醒由系统闹钟触发,所以本应用不需要一直运行。但它需要「能被系统启动」的权限 —— 而大多数国产 ROM 默认禁止这一点。",
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SetupStep(
            index = 1,
            title = Lang.t("Battery whitelist", "电池优化白名单"),
            body = Lang.t(
                "Without this the system freezes the app and its alarms stop firing.",
                "不加白名单,系统会冻结应用,闹钟随之停止触发。",
            ),
            done = batteryOk,
            action = Lang.t("Open", "去设置"),
            onClick = haptics.clicking { requestBatteryWhitelist(ctx, vm) },
        )

        SetupStep(
            index = 2,
            title = Lang.t("Exact alarms", "精确闹钟"),
            body = Lang.t(
                "Lets reminders fire at the exact minute instead of whenever the system feels like it.",
                "让提醒在准确的那一分钟触发,而不是等系统有空才发。",
            ),
            done = alarmsOk,
            action = Lang.t("Open", "去设置"),
            onClick = haptics.clicking { openExactAlarmSettings(ctx) },
        )

        // 自启动/关联启动/后台行为读不到状态 —— 没有公共 API,所以只能引导、
        // 无法打勾。诚实地说明,而不是假装已完成。
        // EN: auto-start / associated start / background behaviour cannot be read
        // — there is no public API — so this step can guide but never tick itself.
        // Say so rather than pretending it's satisfied.
        SetupStep(
            index = 3,
            title = Lang.t("Auto-start & background", "自启动 与 后台行为"),
            body = Lang.t(
                "Turn on Auto-start, Associated start, and \"Allow background activity\". The app cannot read or set these, so check them yourself.",
                "请打开「自启动」「关联启动」和「完全允许后台行为」。这三项应用既读不到也改不了,需要你自己确认。",
            ),
            done = null,
            action = Lang.t("Open", "去设置"),
            onClick = haptics.clicking { openAutoStartSettings(ctx) },
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    Lang.t("Verify it works", "验证是否生效"),
                    style = MaterialTheme.typography.titleSmall,
                    color = brandPrimary(),
                )
                Text(
                    Lang.t(
                        "Arm a test alarm, lock the screen, and wait 30 seconds. If it rings, reminders will too.",
                        "挂一个测试闹钟,锁屏等 30 秒。响了就说明提醒也能到。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = haptics.clicking {
                        ReminderAlarms.scheduleSelfTest(ctx, 30)
                        vm.showMessage(
                            Lang.t(
                                "Armed — lock the screen and wait 30s.",
                                "已挂上 —— 请锁屏等待 30 秒。",
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Test the alarm (30s)", "测试闹钟(30秒)")) }
            }
        }

        Button(
            onClick = haptics.clicking {
                Prefs.put(ctx, Prefs.KEY_SETUP_DONE, "1")
                vm.finishSetup()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(Lang.t("Done", "完成")) }
        TextButton(
            onClick = haptics.clicking {
                Prefs.put(ctx, Prefs.KEY_SETUP_DONE, "1")
                vm.finishSetup()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                Lang.t("Skip — I'll do it later", "跳过,稍后再说"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            Lang.t(
                "You can reopen this from Settings → Background.",
                "以后可以从「设置 → 后台运行」再回到这里。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 一个引导步骤。done=null 表示状态无法读取(只能引导,不能打勾)。 */
@Composable
private fun SetupStep(
    index: Int,
    title: String,
    body: String,
    done: Boolean?,
    action: String,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (done) {
                        true -> "✓"
                        false -> "$index"
                        null -> "?"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (done == true) brandPrimary() else brandError(),
                    modifier = Modifier.padding(end = 10.dp),
                )
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (done != true) {
                OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                    Text(action)
                }
            }
        }
    }
}
