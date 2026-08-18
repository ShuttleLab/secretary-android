package org.shuttlelab.secretary.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.shuttlelab.secretary.data.Lang

/**
 * 未登录时三个主页签共用的引导。
 *
 * 之前三页各写一套:聊天页有完整的两段文案 + 按钮,待办页只有一行字 + 一个描边按钮,
 * 已完成页更简陋 —— 同一个状态在三个 tab 之间长得不一样,像三个不同成熟度的产品。
 * 抽成一个组件,顺便让每页只需要提供"这一页登录后能看到什么"这一句差异化说明。
 *
 * EN: the shared not-logged-in state for the three main tabs. Each screen used to
 * roll its own — chat had two paragraphs and a filled button, todo a single line
 * with an outlined one, done something barer still — so the same state looked like
 * three products of differing maturity. Factored out, with each screen supplying
 * only the one line describing what it will show once logged in.
 */
@Composable
fun LoginPrompt(vm: SecretaryViewModel, detail: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            Lang.t("Log in to get started", "登录后开始使用"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(
            Lang.t(
                "Nothing is synced until you log in.",
                "登录之前不会同步任何数据。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Button(
            onClick = rememberHaptics(vm).clicking { vm.navigate(SecretaryViewModel.Screen.Auth) },
            modifier = Modifier.padding(top = 24.dp),
        ) {
            Text(Lang.t("Log in / Register", "登录 / 注册"))
        }
    }
}
