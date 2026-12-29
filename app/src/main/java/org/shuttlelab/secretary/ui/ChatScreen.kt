package org.shuttlelab.secretary.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.MessageDto
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.voice.appendDictation

/**
 * 聊天页:默认显示最近 20 条(最新在底部),滑到顶部自动加载更早的历史。
 * 任务通过自然语言让助手创建,输入框右侧提供听写和发送按钮。
 *
 * EN: chat screen — newest 20 messages by default (newest at the bottom);
 * scrolling to the top loads older history. Tasks are created by the assistant
 * from natural language, so dictation edits the draft and sending stays explicit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(vm: SecretaryViewModel = viewModel()) {
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val haptics = rememberHaptics(vm)

    LaunchedEffect(Unit) { vm.refreshMessages() }

    // 未登录:三个主页签共用同一套引导(见 LoginPrompt)。
    if (!vm.loggedIn) {
        LoginPrompt(
            vm,
            Lang.t(
                "Chat with the assistant to create todos and reminders in plain language.",
                "用日常语言跟助手对话,就能创建待办和提醒。",
            ),
        )
        return
    }

    fun withDictation(text: String): TextFieldValue {
        val combined = appendDictation(input.text, text)
        return TextFieldValue(combined, TextRange(combined.length))
    }
    val voice = rememberVoiceInput(vm) { input = withDictation(it) }

    Column(Modifier.fillMaxSize().imePadding()) {
        // 离线横幅。与待办页同一套规则:必须**同时**说明"这是缓存"和"最后同步于何时" —— 少了时间戳
        // 用户无法判断这段对话还是不是最新的。
        // EN: the offline banner, on the same rule as the Todo screen: it must say both "this is
        // cached" AND when it was last synced, since without the timestamp there is no way to judge
        // whether the conversation is still current.
        if (vm.messagesOffline) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Filled.CloudOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        Lang.t("Offline — showing the last synced messages. Last synced ", "离线 · 显示最后一次同步的消息。同步于 ") +
                            (vm.messagesCachedAt.takeIf { it.isNotBlank() }
                                ?.let { Times.format(it, vm.timezone) }
                                ?: Lang.t("unknown", "未知")),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        val listState = rememberLazyListState()
        // reverseLayout:索引 0 在底部 = 最新消息。键盘弹出、视口变小时,底部
        // 锚定的最新几条天然保持可见,无需监听键盘事件;上滑(列表末尾)加载更早。
        // EN: reverseLayout pins the newest message (index 0) to the bottom, so
        // opening the keyboard (shrinking viewport) keeps the newest visible
        // with no IME listening; scrolling up (end of list) loads older pages.
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 「思考中」做成和助手气泡同形状,而不是一行裸文字 —— 视觉上它就是
            // "下一条回复正在来",位置和样式都该和回复一致。
            // EN: render "thinking" as an assistant-shaped bubble rather than a bare
            // line of text — it stands for the reply that is on its way, so it
            // belongs in the same place and shape as one.
            item(key = "thinking") {
                AnimatedVisibility(
                    visible = vm.chatBusy,
                    enter = fadeIn(Motion.elementSpec()) + expandVertically(Motion.elementSpec()),
                    exit = fadeOut(Motion.elementSpec()) + shrinkVertically(Motion.elementSpec()),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            shape = RoundedCornerShape(
                                topStart = 18.dp, topEnd = 18.dp,
                                bottomStart = 6.dp, bottomEnd = 18.dp,
                            ),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(Lang.t("thinking…", "思考中…"), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            // 空对话:给出可直接点发的例子,而不是一片空白。
            //
            // 这是本 App 里最需要引导的一屏:任务不是用表单建的,是**说出来**的 —— 而"能说
            // 什么、说到什么程度它能听懂"是用户唯一无从猜测的事。一个空白的输入框只会让人
            // 打一句"你好"然后不知道下一步。例子做成可点击:读懂一个例子和亲手发出去一次,
            // 学到的东西完全不同,而打字的成本恰恰是新用户最不愿付的那一笔。
            //
            // 只在真的没有任何历史时出现,清空聊天记录之后也会回来 —— 那时用户同样面对空白。
            //
            // EN: an empty conversation gets tappable examples rather than blank space. This is
            // the screen most in need of guidance in the whole app: tasks are not built from a
            // form, they are SAID — and what one can say, and how much of it will be
            // understood, is the one thing a user cannot guess. An empty input box just draws
            // a "hello" and then a shrug. The examples are tappable because reading one and
            // actually sending one teach different things, and typing is exactly the cost a
            // new user is least willing to pay. Shown only when there is genuinely no history,
            // so it returns after clearing the chat — where the user faces the same blankness.
            if (vm.messages.isEmpty() && !vm.chatBusy && !vm.messagesOffline) {
                item(key = "empty-chat") {
                    ChatEmptyState(onPick = { text ->
                        if (!voice.active) {
                            haptics.confirm()
                            vm.sendChat(text)
                        }
                    })
                }
            }
            items(vm.messages.asReversed(), key = { it.id }) { m ->
                // 气泡进场:淡入 + 从下方轻推。新消息"长出来"而不是凭空替换掉一块区域。
                // EN: bubbles fade in with a small nudge from below, so a new message grows
                // into place instead of a region of the screen being swapped out.
                ChatBubble(
                    m,
                    haptics = haptics,
                    modifier = Modifier.animateItem(
                        fadeInSpec = Motion.elementSpec(),
                        placementSpec = Motion.elementSpec(),
                        fadeOutSpec = Motion.elementSpec(),
                    ),
                    onCopied = { vm.showMessage(Lang.t("Copied", "已复制")) },
                )
            }
            // 顶部(列表末尾):加载更早的历史提示。
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        vm.loadingOlder -> CircularProgressIndicator(
                            Modifier.padding(8.dp).size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        vm.hasMoreMessages -> Text(
                            Lang.t("Scroll up for older messages…", "上滑加载更早的消息…"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp),
                        )
                        else -> {}
                    }
                }
            }
        }
        // 新消息到达时滚到底部。用 animateScrollToItem 而不是 scrollToItem:后者是瞬移,
        // 一条新气泡出现的同时视口跳一下,看不出"列表往上走了一格"。只在已经贴近底部时
        // 才滚 —— 用户正在往上翻历史时把他拽回来是最令人恼火的一种"贴心"。
        // EN: scroll to the bottom when a message arrives, animated rather than instant: a
        // jump-cut hides the fact that the list moved up by one. Only when already near the
        // bottom — yanking someone back down while they are reading older history is the most
        // irritating kind of helpfulness.
        LaunchedEffect(vm.messages.size, vm.chatBusy) {
            if (vm.messages.isNotEmpty() && listState.firstVisibleItemIndex <= 2) {
                listState.animateScrollToItem(0)
            }
        }
        // 滑到顶部(reverseLayout 下即列表末尾)→ 加载更早的历史。
        //
        // 这里原来还有第二个 LaunchedEffect,判断 `firstVisibleItemIndex == 0` 就加载更早。
        // 那是照非反转列表写的,而本列表 reverseLayout=true —— 索引 0 是**最新**那条、在
        // **底部**。于是它的真实含义是"用户正待在底部",也就是聊天页的默认状态:一打开就
        // 会白拉一页更早的历史,每次滚回底部再拉一次。删掉,只留下面这个按"接近末尾=接近
        // 最旧"判断的。
        //
        // EN: scrolling to the top (which under reverseLayout is the END of the list) loads
        // older history. There used to be a second LaunchedEffect here that loaded older
        // messages when `firstVisibleItemIndex == 0`. That was written for a non-reversed
        // list, but this one has reverseLayout=true — index 0 is the NEWEST message, at the
        // BOTTOM. So what it actually meant was "the user is sitting at the bottom", the
        // default state of the chat screen: opening it fetched an extra page nobody asked
        // for, and every scroll back to the bottom fetched another. Removed; only the check
        // below, which correctly treats "near the end" as "near the oldest", remains.
        LaunchedEffect(listState) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
                .collect { lastVisible ->
                    val total = listState.layoutInfo.totalItemsCount
                    if (lastVisible != null && total > 0 &&
                        lastVisible >= total - 3 &&
                        vm.hasMoreMessages && !vm.loadingOlder
                    ) {
                        vm.loadOlderMessages()
                    }
                }
        }

        VoiceStatus(voice)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = if (voice.active) withDictation(voice.preview) else input,
                readOnly = voice.active,
                onValueChange = { if (!voice.active) input = it },
                // 离线时禁用而不是排队:一条消息的价值在于**当时**得到回应,几小时后自动发出去
                // 只会换来一个用户已经不在等的答案。占位符直接说明原因,而不是留一个点了没反应的框。
                // EN: disabled offline rather than queued — a message's value is a reply AT THE
                // TIME, and sending it hours later earns an answer nobody is waiting for any more.
                // The placeholder says why instead of leaving a box that does nothing.
                enabled = !vm.messagesOffline,
                placeholder = {
                    Text(
                        if (vm.messagesOffline) Lang.t("Offline — pull the app back online to chat", "离线 —— 恢复网络后才能对话")
                        else Lang.t("say something…", "说句话…"),
                    )
                },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
            VoiceButton(voice, haptics)
            FilledIconButton(
                onClick = {
                    if (input.text.isNotBlank() && !voice.active) {
                        haptics.confirm()
                        vm.sendChat(input.text)
                        input = TextFieldValue()
                    }
                },
                enabled = input.text.isNotBlank() && !voice.active && !vm.chatBusy && !vm.messagesOffline,
                modifier = Modifier.padding(bottom = 4.dp).size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = Lang.t("Send", "发送"))
            }
        }
    }

    if (vm.clearChatPending) {
        AlertDialog(
            onDismissRequest = { vm.clearChatPending = false },
            title = { Text(Lang.t("Clear chat history?", "清空聊天记录?")) },
            text = { Text(Lang.t("This permanently deletes the whole conversation.", "将永久删除全部聊天记录,无法恢复。")) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.warn()
                    vm.clearChatPending = false
                    vm.clearChat()
                }) { Text(Lang.t("Clear", "清空")) }
            },
            dismissButton = {
                TextButton(onClick = haptics.clicking { vm.clearChatPending = false }) {
                    Text(Lang.t("Cancel", "取消"))
                }
            },
        )
    }
}

/**
 * 一条消息气泡。
 *
 * 文本包在 [SelectionContainer] 里,所以可以长按选词、拖动选区、用系统菜单复制 ——
 * Compose 的 Text 默认**不可选中**,消息里的时间、地址、模型给的建议都没法取出来。
 * 另外补一个「长按整条复制」:移动端选一段文字很别扭,而绝大多数情况用户要的就是
 * 整条,一次长按直接进剪贴板。
 *
 * EN: the text sits in a SelectionContainer so it can be long-pressed, ranged and
 * copied through the system menu — Compose Text is NOT selectable by default, so
 * times, addresses and the assistant's suggestions could not be lifted out at all.
 * A long-press-to-copy-all is added on top: dragging a selection on a phone is
 * fiddly, and what people almost always want is the whole message.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubble(
    m: MessageDto,
    haptics: Haptics,
    modifier: Modifier = Modifier,
    onCopied: () -> Unit,
) {
    val mine = m.role == "user"
    val ctx = LocalContext.current
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            // 深色主题下 primary 是浅靛蓝、onPrimary 是深靛蓝(M3 色调板规则),所以
            // 自己的气泡在两套主题下都是"品牌色填充 + 对比色文字",不需要特殊处理。
            // EN: with the M3 tonal palette the dark theme's primary is a light
            // indigo and onPrimary a dark one, so an own-message bubble is
            // brand-filled with contrasting text in both themes automatically.
            color = if (mine) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (mine) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(
                topStart = 18.dp, topEnd = 18.dp,
                bottomStart = if (mine) 18.dp else 6.dp,
                bottomEnd = if (mine) 6.dp else 18.dp,
            ),
            // 按屏宽取比例而不是写死 300dp —— 小屏会挤、大屏/平板会显得空。
            // EN: a fraction of the width rather than a hard 300dp, which cramps
            // small screens and looks lost on large ones.
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .wrapContentWidth(if (mine) Alignment.End else Alignment.Start)
                .combinedClickable(
                    onClick = {},
                    onLongClick = {
                        // 长按本来完全没有反馈。长按是个"要等一会儿才生效"的手势,没有震动的话用户
                        // 无从知道它到底触发了没有 —— 于是要么松手太早,要么一直按着。这一下震动
                        // 正是这个手势缺的那半。
                        // EN: the long-press had no feedback at all. It is a gesture that only fires
                        // after a wait, so without a buzz there is no way to know whether it took —
                        // people either release too early or keep holding. This is the missing half.
                        haptics.confirm()
                        copyToClipboard(ctx, m.content)
                        onCopied()
                    },
                ),
        ) {
            SelectionContainer {
                Text(
                    m.content,
                    style = MaterialTheme.typography.bodyLarge,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/**
 * 空对话引导:一句说明 + 四个可点即发的例子。
 *
 * 例子刻意覆盖四种不同的能力,而不是四个同类句子 —— 一次性提醒、循环提醒、无提醒的待办、
 * 回顾查询。用户从中该学到的不是"这四句能用",而是"这类话都能用"。
 *
 * EN: empty-conversation guidance — one line of explanation and four tap-to-send examples.
 * The examples deliberately span four different capabilities rather than four sentences of
 * the same kind: a one-off reminder, a recurring one, a todo with no reminder, and a lookback
 * query. What the user should take away is not "these four work" but "this kind of thing
 * works".
 */
@Composable
private fun ChatEmptyState(onPick: (String) -> Unit) {
    val examples = listOf(
        Lang.t("Remind me to submit the report tomorrow at 3pm", "提醒我明天下午3点交报告"),
        Lang.t("Every weekday at 8am, remind me to stand up", "每个工作日早上8点提醒我起立活动"),
        Lang.t("Add a todo: renew my passport", "加个待办:续护照"),
        Lang.t("What did I get done this week?", "我这周做了啥?"),
    )
    Column(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            Lang.t("Just say it in plain words", "直接用大白话说"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            Lang.t(
                "Todos and reminders are created from what you say — there is no form to fill in. Tap an example to try it.",
                "待办和提醒都是从你说的话里建出来的,不需要填表单。点一个例子试试。",
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        examples.forEach { text ->
            Surface(
                onClick = { onPick(text) },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
