package org.shuttlelab.secretary.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.ui.theme.brandError
import org.shuttlelab.secretary.ui.theme.brandPrimary

/**
 * 账号页:这个账号是谁、能从哪些渠道到达、以及两个终局操作(退出登录 / 删除账号)。
 *
 * 为什么单独一页:这些东西原来散在两处 —— 「通知渠道」和「登录账号」是设置页里相邻却
 * 互不相关的两张卡片,而顶栏点用户名直接弹「退出登录?」。点自己的名字得到一个退出确认
 * 框是个陷阱:名字看起来像"查看我的账号",不像"注销"。现在点名字进这一页,退出只是页面
 * 里的一个选项。
 *
 * 顺序是刻意的:先说明身份,再是渠道(日常真正会来改的东西),破坏性操作垫在最后。
 *
 * EN: the account page — who this account is, which channels reach it, and the two
 * terminal actions (log out / delete). It exists as its own page because these were
 * split across two adjacent-but-unrelated Settings cards, while tapping the username
 * in the top bar fired a "Log out?" dialog straight away. Tapping your own name and
 * getting a logout confirmation is a trap: a name reads as "view my account", not as
 * "sign out". Now the name opens this page and logging out is merely one option on it.
 * The order is deliberate: identity, then channels (the part people actually come to
 * change), with the destructive actions last.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(vm: SecretaryViewModel = viewModel()) {
    val ctx = LocalContext.current
    val haptics = rememberHaptics(vm)
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(vm.loggedIn) { if (vm.loggedIn) vm.refreshIdentities() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(Lang.t("Account", "账号")) },
                navigationIcon = {
                    IconButton(onClick = haptics.clicking { vm.back() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = Lang.t("Back", "返回"),
                        )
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
            if (!vm.loggedIn) {
                Text(
                    Lang.t("Not logged in.", "尚未登录。"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = haptics.clicking { vm.navigate(SecretaryViewModel.Screen.Auth) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Log in", "登录")) }
                return@Column
            }

            // 停用状态优先于一切:此时每个请求都会失败,不说明原因用户只会以为是网络问题。
            // EN: a disabled account comes first — every request fails, and without
            // saying why the user can only read it as a network problem.
            if (vm.accountDisabled) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        Lang.t(
                            "This account has been disabled by an administrator. Reminders and chat will not work until it is re-enabled.",
                            "该账号已被管理员停用。在恢复之前,提醒与聊天都无法使用。",
                        ),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            // ---- 身份 ----
            AccountCard {
                Text(
                    "@${vm.username.ifBlank { "?" }}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = brandPrimary(),
                )
                InfoLine(Lang.t("This device", "本设备"), vm.deviceName)
                InfoLine(Lang.t("Timezone", "时区"), vm.timezone)
                // 设备时区与账号时区不一致 —— 提示并给一键切换。改账号时区会平移这个账号下
                // 所有提醒的触发时刻(其它设备和 Telegram 上同样生效),所以由用户决定。
                // EN: the device zone differs from the account's — say so and offer one tap.
                // Changing the account zone shifts when every reminder fires, everywhere
                // including other devices and Telegram, so it stays the user's call.
                vm.deviceTimezone?.let { device ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            Lang.t(
                                "This device is in $device. Reminder times are computed in the account timezone above, so they will fire on ${vm.timezone} time.",
                                "本设备当前时区是 $device。提醒时刻按上面的账号时区计算,也就是会按 ${vm.timezone} 的时间触发。",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = haptics.clicking { vm.adoptDeviceTimezone() },
                            enabled = !vm.actionBusy,
                        ) { Text(Lang.t("Use $device", "改为 $device")) }
                    }
                }
                // 服务器地址**不**放在这里。它已经在「设置 → 关于」里了,而这一页回答的是"这个账号
                // 是谁、能从哪里到达它";服务器是部署事实,与账号无关,而且它对每个用户都一样 ——
                // 放在账号页只是把一行永远不变、也永远不需要在这里被看到的文字塞进最上面那张卡片。
                // EN: the server URL is deliberately NOT here. It already appears under Settings →
                // About, and this page answers "who is this account and where can it be reached";
                // the server is a deployment fact, unrelated to the account and identical for every
                // user — putting it here only pushes a line that never changes, and never needs to be
                // read here, into the top card.
            }

            // ---- 通知渠道 ----
            // 一个账号可以从多个入口到达:App、手机上的 Telegram、电脑上的 Telegram。
            // 提醒会送到每一处 —— 它们是彼此独立的通道,各收一份是目的而不是重复。
            // EN: one account, several front doors — the app, Telegram on a phone,
            // Telegram on a desktop. A reminder goes to all of them; those are
            // independent channels, so receiving it in each is the point.
            AccountCard(Lang.t("Notification channels", "通知渠道")) {
                Text(
                    Lang.t(
                        "Reminders are delivered to every linked channel, on every device you use it on. You can link more than one account per platform.",
                        "提醒会送到每一个已关联的渠道,你在用的每台设备上都会收到。同一个平台也可以关联多个账号。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val err = vm.identitiesError
                when {
                    err != null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "⚠ " + Lang.t("Couldn't load channels: ", "渠道列表加载失败:") + err,
                                style = MaterialTheme.typography.bodySmall,
                                color = brandError(),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = haptics.clicking { vm.refreshIdentities() }) {
                                Text(Lang.t("Retry", "重试"))
                            }
                        }
                    }
                    vm.loadingIdentities && vm.identities.isEmpty() -> {
                        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    else -> vm.identities.forEach { ident ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    channelName(ident.platform),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    ident.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (ident.createdAt.isNotBlank()) {
                                    Text(
                                        Lang.t("Linked ", "关联于 ") + Times.format(ident.createdAt, vm.timezone),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            // 只有一个渠道时不显示解绑 —— 服务端会拒绝(账号会变成任何入口
                            // 都到不了),提前藏起来免得用户点了才被告知不行。
                            // EN: hide unlink when there is only one channel; the server
                            // refuses it (the account would become unreachable by any
                            // front door), so don't offer a tap that can only fail.
                            if (vm.identities.size > 1) {
                                TextButton(onClick = { haptics.warn(); vm.unlinkIdentity(ident.id) }) {
                                    Text(Lang.t("Unlink", "解除"), color = brandError())
                                }
                            }
                        }
                    }
                }

                LinkTelegram(vm, ctx) { text ->
                    copyToClipboard(ctx, text)
                    vm.showMessage(Lang.t("Copied", "已复制"))
                }
            }

            // ---- 安全 ----
            AccountCard(Lang.t("Security", "安全")) {
                OutlinedButton(
                    onClick = haptics.clicking { vm.changePasswordPending = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Change password", "修改密码")) }
                Text(
                    Lang.t(
                        "Changing it does not sign out your other devices or unlink Telegram — those have their own controls, above and in Settings.",
                        "修改密码不会让你的其它设备下线,也不会解除 Telegram 关联 —— 那两件事各有自己的入口(上面的通知渠道,以及设置页)。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---- 终局操作 ----
            AccountCard(Lang.t("Sign out & deletion", "退出与删除")) {
                OutlinedButton(
                    onClick = haptics.clicking { showLogoutConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Log out", "退出登录")) }
                // 删除账号:Play 强制要求应用内可达。用错误色,且必须输入用户名确认 ——
                // 这个操作不可撤销,不能一键误触。
                // EN: account deletion — Play requires it to be reachable in-app. In the
                // error colour and gated behind typing the username: it is irreversible
                // and must not be a one-tap mistake.
                TextButton(
                    onClick = haptics.clicking { vm.deleteAccountPending = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Delete account", "删除账号"), color = brandError()) }
                Text(
                    Lang.t(
                        "Logging out only affects this device. Deleting removes the account and everything in it, everywhere.",
                        "退出登录只影响本设备。删除账号会连同其中的一切一并移除,所有渠道都不再可用。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text(Lang.t("Log out?", "退出登录?")) },
            text = {
                Text(
                    Lang.t(
                        "This device will stop receiving reminders. Your tasks stay on the server, and any linked Telegram keeps working.",
                        "本设备将不再收到提醒。任务仍保留在服务器上,已关联的 Telegram 也照常工作。",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.warn()
                    showLogoutConfirm = false
                    vm.logout()
                }) { Text(Lang.t("Log out", "退出登录"), color = brandError()) }
            },
            dismissButton = {
                TextButton(onClick = haptics.clicking { showLogoutConfirm = false }) {
                    Text(Lang.t("Cancel", "取消"))
                }
            },
        )
    }

    DeleteAccountDialog(vm)
    ChangePasswordDialog(vm)
}

/**
 * 修改密码对话框。
 *
 * 要旧密码,是因为设备 key 和旧密码证明的不是同一件事:key 只说明"这台设备登录过",而它在设备被交给
 * 别人、忘记锁屏之后依然有效;旧密码说明的是"正在做这件事的人知道那个即将被替换的秘密"。
 *
 * 两次输入新密码,不是形式主义:密码是遮蔽显示的,打错一个字符的结果是"下次登录不上,而且不知道自己
 * 打的是什么"。这个错误没有任何补救途径,只能走重置流程。
 *
 * EN: the change-password dialog. The old password is required because a device key and the old
 * password prove different things: a key only says this device was logged in once, and it survives
 * being handed to someone else or left unlocked, while the old password says the person doing this
 * knows the secret being replaced.
 *
 * The new password is typed twice, and that is not ceremony: the field is masked, so one mistyped
 * character means "cannot log in next time, and no idea what was typed". That mistake has no recovery
 * other than the reset flow.
 */
@Composable
private fun ChangePasswordDialog(vm: SecretaryViewModel) {
    if (!vm.changePasswordPending) return
    val haptics = rememberHaptics(vm)
    var old by rememberSaveable { mutableStateOf("") }
    var new1 by rememberSaveable { mutableStateOf("") }
    var new2 by rememberSaveable { mutableStateOf("") }
    val mismatch = new2.isNotEmpty() && new1 != new2
    val tooShort = new1.isNotEmpty() && new1.length < 8
    val canSubmit = old.isNotEmpty() && new1.length >= 8 && new1 == new2 && !vm.passwordBusy

    AlertDialog(
        onDismissRequest = { vm.changePasswordPending = false },
        title = { Text(Lang.t("Change password", "修改密码")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PasswordField(old, { old = it }, Lang.t("Current password", "当前密码"), ContentType.Password)
                PasswordField(new1, { new1 = it }, Lang.t("New password", "新密码"), ContentType.NewPassword)
                PasswordField(new2, { new2 = it }, Lang.t("New password again", "再输一次新密码"), ContentType.NewPassword)
                when {
                    tooShort -> Text(
                        Lang.t("At least 8 characters", "至少 8 位"),
                        style = MaterialTheme.typography.bodySmall,
                        color = brandError(),
                    )
                    mismatch -> Text(
                        Lang.t("The two new passwords do not match", "两次输入的新密码不一致"),
                        style = MaterialTheme.typography.bodySmall,
                        color = brandError(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = haptics.clicking { vm.changePassword(old, new1) { old = ""; new1 = ""; new2 = "" } },
                enabled = canSubmit,
            ) { Text(Lang.t("Change", "修改")) }
        },
        dismissButton = {
            TextButton(onClick = haptics.clicking { vm.changePasswordPending = false }) {
                Text(Lang.t("Cancel", "取消"))
            }
        },
    )
}

/** 密码输入框:密码键盘 + 遮蔽 + 自动填充语义。三样一起,少一样就有具体代价(见 AuthScreen)。 */
@Composable
internal fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    contentType: ContentType,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.contentType = contentType },
    )
}

/**
 * 关联 Telegram 的流程:取码 → 打开 bot → 完成。
 * 服务端把码兑换成关联关系,App 侧只负责把码送到用户手上。
 * EN: the Telegram linking flow — get a code, open the bot, done. The server turns
 * the code into a link; the app's only job is getting the code into the user's hands.
 */
@Composable
private fun LinkTelegram(vm: SecretaryViewModel, ctx: Context, onCopy: (String) -> Unit) {
    val haptics = rememberHaptics(vm)
    val code = vm.linkCode
    if (code == null) {
        // 标签既随状态变化,也不写死平台名。原来一律是「关联 Telegram」,那句话有两处错:
        //
        //  - 已经关联过 Telegram 之后它还是那句,读起来像"这件事还没做",而实际动作是**再加一个**;
        //  - 它把 Telegram 写死了,于是 Discord 在整个 App 里没有任何入口 —— 而 Discord 已经能用了。
        //
        // 改成中性措辞而不是列出平台名:一般用户走不通 Discord(必须先和 bot 有共同服务器,那是
        // Discord 的平台规则),所以在这里推销它只会造出一条死路。具体发到哪里,由下面的深链按钮
        // (Telegram)和 `/link` 命令(任何平台)分别说明。
        //
        // EN: the label now follows state and names no platform. It always read "Link Telegram",
        // which was wrong twice over: after Telegram is already linked it still says that, reading as
        // "not done yet" when the action is to add ANOTHER; and hardcoding Telegram left Discord with
        // no entry point anywhere in the app, though Discord works. Neutral wording rather than a
        // platform list, because an ordinary user cannot complete the Discord path (it requires
        // sharing a server with the bot first — Discord's rule), so advertising it here would only
        // manufacture a dead end. Where to send it is answered below by the deep-link button
        // (Telegram) and the /link command (any platform).
        val hasChatChannel = vm.identities.any { it.platform != "android" }
        OutlinedButton(
            onClick = haptics.clicking { vm.requestLinkCode() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !vm.actionBusy,
        ) {
            Text(
                if (hasChatChannel) Lang.t("Link another channel", "再关联一个渠道")
                else Lang.t("Link a chat channel", "关联聊天渠道"),
            )
        }
        return
    }
    Text(code, style = MaterialTheme.typography.headlineMedium, color = brandPrimary())
    Text(
        Lang.t("Valid for ${vm.linkCodeTtl} minutes.", "${vm.linkCodeTtl} 分钟内有效。"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // 首选:直接打开 Telegram 到正确的 bot。只给一串码却不说发给哪个 bot,用户无从下手。
    // 服务端未配置 Telegram 时 linkUrl 为空,那就退回显示命令让用户自己找 bot。
    // EN: preferred path — open Telegram straight at the right bot. A bare code with no
    // destination leaves the user nowhere to go. linkUrl is empty when Telegram isn't
    // configured server-side, in which case fall back to the command to send.
    if (vm.linkUrl.isNotBlank()) {
        Button(
            onClick = haptics.clicking { openExternalUrl(ctx, vm.linkUrl) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(Lang.t("Open Telegram and link", "打开 Telegram 完成关联")) }
        Text(
            // 有深链时**不**枚举平台。深链按钮本身已经说明了是 Telegram,而把其它已配置的平台也
            // 列出来会把一般用户引向 Discord —— 那条路要求他先加入一个共同服务器(Discord 的平台
            // 规则,不是我们的选择),而"为了用提醒功能先加入一个聊天服务器"对一般用户根本讲不通。
            // 说出一个用户走不通的渠道名,比不说更糟:他会去试,然后卡在"找不到 bot"上,而界面没有
            // 任何解释。Discord 是给知道自己在做什么的人留的路,不需要在这里推销。
            // EN: with a deep link present, platforms are deliberately NOT enumerated. The button
            // already says Telegram, and listing the other configured platforms would send an
            // ordinary user towards Discord — a path that requires first joining a mutual server
            // (Discord's platform rule, not our choice), and "join a chat server in order to use
            // reminders" does not make sense to an ordinary user. Naming a channel someone cannot
            // actually use is worse than silence: they try it, get stuck at "cannot find the bot",
            // and the UI has explained nothing. Discord is a path for people who know what they are
            // doing; it does not need advertising here.
            Lang.t(
                "Telegram will open the bot — tap START to finish. On a desktop, send this to the Secretary bot instead:",
                "Telegram 会打开对应的 bot —— 点「开始」即可完成。在电脑上,请改为把下面这条发给 Secretary bot:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text(
            // 没有深链时才枚举平台 —— 此时用户手里只有一串码,不说清发给哪里就是真的死路,
            // 而这也正是 platforms 这个字段存在的理由。
            // EN: platforms are enumerated only when there is no deep link — there the user holds a
            // bare code, and not saying where to send it is a genuine dead end, which is precisely
            // what the platforms field exists for.
            Lang.t(
                "Send this to the Secretary bot on ${vm.linkTargets}:",
                "请在 ${vm.linkTargets} 里把下面这条发给 Secretary bot:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text("/link $code", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = haptics.clicking { onCopy("/link $code") },
            modifier = Modifier.weight(1f),
        ) { Text(Lang.t("Copy command", "复制命令")) }
        OutlinedButton(
            onClick = haptics.clicking {
                vm.linkCode = null
                vm.refreshIdentities()
            },
            modifier = Modifier.weight(1f),
        ) { Text(Lang.t("Done", "完成")) }
    }
}

/**
 * 删除账号确认:必须原样输入用户名。二次确认不是走过场 —— 这个操作会连带删除服务端上的
 * 全部任务、聊天与日志,且不可恢复,所以刻意做成"打字才能继续",而不是一个「确定」按钮。
 * EN: deletion confirmation, gated on typing the username. The extra step is not
 * ceremony: it erases every task, message and journal entry on the server and cannot be
 * undone, so it deliberately requires typing rather than one more OK.
 */
@Composable
internal fun DeleteAccountDialog(vm: SecretaryViewModel) {
    if (!vm.deleteAccountPending) return
    val haptics = rememberHaptics(vm)
    var typed by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.deleteAccountPending = false },
        title = { Text(Lang.t("Delete account?", "删除账号?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    Lang.t(
                        "This permanently deletes your account and everything in it — todos, reminders, chat history and journal — on the server. It cannot be undone.",
                        "这将永久删除你的账号及服务器上的全部内容 —— 待办、提醒、聊天记录与日志。无法恢复。",
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    Lang.t("Type your username to confirm:", "请输入你的用户名以确认:") + " " + vm.username,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { haptics.warn(); vm.deleteAccount(typed) },
                enabled = typed.trim().equals(vm.username, ignoreCase = true) && !vm.actionBusy,
            ) { Text(Lang.t("Delete permanently", "永久删除"), color = brandError()) }
        },
        dismissButton = {
            TextButton(onClick = haptics.clicking { vm.deleteAccountPending = false }) {
                Text(Lang.t("Cancel", "取消"))
            }
        },
    )
}

/** 渠道显示名。"android" 对用户没有意义 —— 他看到的是这个 App 本身。 */
private fun channelName(platform: String): String = when (platform) {
    "android" -> Lang.t("This app", "本应用")
    else -> platform.replaceFirstChar { it.uppercase() }
}

/** 分组卡片:可选标题 + 内容。 */
@Composable
private fun AccountCard(
    title: String? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = brandPrimary())
            }
            content()
        }
    }
}

/** 一行"标签 — 值"。 */
@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
