package org.shuttlelab.secretary.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.ui.theme.brandError

/**
 * 登录 / 注册页。顶部有返回箭头 + 中英文切换;登录成功自动完成全套配置
 * (拉 /me、起保活、注册 FCM)。
 *
 * EN: login/register screen with a back arrow and a language toggle; logging
 * in completes the whole setup (fetch /me, start keep-alive, register FCM).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(vm: SecretaryViewModel = viewModel()) {
    val ctx = LocalContext.current
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var registerMode by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val haptics = rememberHaptics(vm)
    var showReset by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(Lang.t("Account", "账号")) },
                navigationIcon = {
                    IconButton(onClick = haptics.clicking { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = Lang.t("Back", "返回"))
                    }
                },
                actions = {
                    // 登录页自带语言切换,首次安装也能直接切中文。
                    // EN: language toggle right on the login screen.
                    FilterChip(
                        selected = Lang.current == "en",
                        onClick = haptics.selecting { Lang.set(ctx, "en") },
                        label = { Text("EN") },
                    )
                    FilterChip(
                        selected = Lang.current == "zh",
                        onClick = haptics.selecting { Lang.set(ctx, "zh") },
                        label = { Text("中文") },
                    )
                },
            )
        },
    ) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Secretary",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    Lang.t("Your todo, reminder & journal assistant", "你的待办、提醒、日志助手"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            /*
             * 键盘、回车键行为、自动填充 —— 这三样以前一样都没有,而这是全 App 唯一挡在
             * 每个新用户面前的表单:
             *
             *  - 密码框用的是**默认文本键盘**,于是输入法的候选词、自动纠错、首字母大写全都
             *    作用在密码上。`KeyboardType.Password` 才会让输入法关掉这些。
             *  - 没有 imeAction:用户名打完只能手点密码框,密码打完只能手点按钮。
             *  - 没有 autofill 语义,**密码管理器认不出这是登录表单**,填不了也存不了。
             *    Compose 里靠 `semantics { contentType = ... }` 声明。
             *
             * 注册与登录用不同的 contentType:注册时应提示密码管理器"生成并保存新密码",
             * 登录时应提示它"填已有的" —— 两者混用会让管理器在注册页去填一个旧密码。
             *
             * EN: keyboard type, enter-key behaviour and autofill — none of which existed, on
             * the one form every new user has to get through. The password field used the
             * DEFAULT text keyboard, so suggestions, autocorrect and auto-capitalisation all
             * applied to a password; KeyboardType.Password is what makes an IME turn those off.
             * With no imeAction, finishing the username meant reaching for the password field
             * and finishing the password meant reaching for the button. And with no autofill
             * semantics, password managers could not recognise this as a login form at all —
             * neither filling nor saving. Register and log-in declare different content types:
             * registering should prompt a manager to generate and save a NEW password, logging
             * in to supply an existing one, and conflating them makes the manager offer an old
             * password on the sign-up screen.
             */
            val submit = {
                haptics.confirm()
                focus.clearFocus()
                vm.auth(username, password, registerMode)
            }
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(Lang.t("Username", "用户名")) },
                singleLine = true,
                supportingText = { Text(Lang.t("3-32 chars: lowercase letters, digits, underscore", "3-32 位小写字母、数字、下划线")) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Username },
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(Lang.t("Password", "密码")) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text(Lang.t("At least 8 characters", "至少 8 位")) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentType = if (registerMode) ContentType.NewPassword
                        else ContentType.Password
                    },
            )

            vm.authError?.let {
                Text(it, color = brandError(), style = MaterialTheme.typography.bodyMedium)
            }

            Button(
                onClick = submit,
                enabled = !vm.authBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (vm.authBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(" " + Lang.t("Please wait…", "请稍候…"))
                } else {
                    Text(if (registerMode) Lang.t("Register", "注册") else Lang.t("Log in", "登录"))
                }
            }

            // 忘记密码。只在登录模式下出现 —— 注册页上它毫无意义。
            // EN: forgot password, shown only in login mode; on the sign-up form it means nothing.
            if (!registerMode) {
                TextButton(
                    onClick = haptics.clicking { showReset = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Forgot password?", "忘记密码?")) }
            }

            OutlinedButton(
                onClick = haptics.selecting {
                    registerMode = !registerMode
                    vm.authError = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (registerMode) Lang.t("Have an account? Log in", "已有账号?去登录")
                    else Lang.t("No account? Register", "没有账号?注册一个"),
                )
            }
        }
    }

    if (showReset) {
        ResetPasswordDialog(vm, initialUsername = username) { showReset = false }
    }
}

/**
 * 忘记密码的两步流程:先让服务端把码发到已关联的聊天渠道,再用码设新密码。
 *
 * 两步放在**同一个对话框**里,而不是两个页面:用户拿到码之后要回到这里输入,而中间跳走再跳回来是最
 * 容易把码丢掉的地方(尤其他正要去 Telegram 看那条消息)。所以码输入框一开始就在,申请之后只是多出
 * 一段提示。
 *
 * 界面**原样展示服务端那句话**,不加自己的判断。服务端对"账号不存在""没有关联聊天渠道""已发送"回同
 * 一句话,以免这个端点变成账号枚举的验证器;客户端要是"帮用户判断一下",就把服务端刻意藏起来的信息
 * 又漏出去了。
 *
 * EN: the two steps of a forgotten password — have the server send a code to a linked chat channel,
 * then set a new password with it. Both live in ONE dialog rather than two screens: the user has to
 * come back here to type the code, and navigating away and back is exactly where a code gets lost,
 * especially while they are switching to Telegram to read it. So the code field is present from the
 * start and requesting only adds a line of guidance.
 *
 * The server's message is shown VERBATIM, with no interpretation. The server answers identically for
 * "no such account", "no linked chat channel" and "sent", so that this is not an
 * account-enumeration oracle — and a client that "helps the user work it out" leaks exactly what the
 * server took care to hide.
 */
@Composable
private fun ResetPasswordDialog(vm: SecretaryViewModel, initialUsername: String, onDismiss: () -> Unit) {
    val haptics = rememberHaptics(vm)
    var username by rememberSaveable { mutableStateOf(initialUsername) }
    var code by rememberSaveable { mutableStateOf("") }
    var new1 by rememberSaveable { mutableStateOf("") }
    var new2 by rememberSaveable { mutableStateOf("") }
    val canConfirm = username.isNotBlank() && code.isNotBlank() &&
        new1.length >= 8 && new1 == new2 && !vm.passwordBusy

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Lang.t("Reset password", "重置密码")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    Lang.t(
                        "The code goes to a chat channel linked to your account, such as Telegram. Accounts with no linked channel need an administrator.",
                        "验证码会发送到你账号已关联的聊天渠道(例如 Telegram)。没有关联任何渠道的账号需要联系管理员。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(Lang.t("Username", "用户名")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = haptics.clicking { vm.requestPasswordReset(username) },
                    enabled = username.isNotBlank() && !vm.passwordBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Lang.t("Send code", "发送验证码")) }

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(Lang.t("Code", "验证码")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(new1, { new1 = it }, Lang.t("New password", "新密码"), ContentType.NewPassword)
                PasswordField(new2, { new2 = it }, Lang.t("New password again", "再输一次"), ContentType.NewPassword)
                if (new2.isNotEmpty() && new1 != new2) {
                    Text(
                        Lang.t("The two passwords do not match", "两次输入不一致"),
                        style = MaterialTheme.typography.bodySmall,
                        color = brandError(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = haptics.clicking { vm.confirmPasswordReset(username, code, new1) { onDismiss() } },
                enabled = canConfirm,
            ) { Text(Lang.t("Set new password", "设置新密码")) }
        },
        dismissButton = {
            TextButton(onClick = haptics.clicking(onDismiss)) { Text(Lang.t("Cancel", "取消")) }
        },
    )
}
