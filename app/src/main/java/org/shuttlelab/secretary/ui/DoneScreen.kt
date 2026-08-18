package org.shuttlelab.secretary.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.JournalDto
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.TaskDto
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.ui.theme.brandError

/**
 * 「已完成」页:按日期分组的**我做过什么**时间线,可搜索、可分页、可清空。
 *
 * 这一页现在有两个来源:已完成的任务,和日志条目。它们合成一条时间线而不是分成两页,因为用户
 * 来这里问的是**一个**问题 ——「我做了什么」—— 而"完成了一条待办"和"记了一笔"都是对它的回答。
 * 拆成两页会要求用户先想清楚当初那件事是被"完成"的还是被"记录"的,而那个区别是我们的实现细节,
 * 不是他的记忆结构。
 *
 * 日志此前在 App 里**完全不可见**:服务端一直有这张表,agent 的 log_task 一直在写它,admin 后台
 * 一直能读它,但没有任何 HTTP 端点 —— 所以登录页写着"你的待办、提醒、日志助手",而产品里连一个
 * 日志界面都没有。
 *
 * 两类条目在同一条时间线上仍然**可区分**,而且是靠含义而不是靠图例区分的:已完成任务是 ✓ 加一条
 * 划掉的正文(它被从待办里勾掉了),日志是一个 · 加正常颜色的正文和它的标签(它从来不在待办里)。
 * 合并的是"回答同一个问题",不是"它们是同一种东西"。
 *
 * EN: the Done screen — a date-grouped "what I did" timeline that can be searched, paged and cleared.
 *
 * It now has two sources, completed tasks and journal entries, merged into one timeline rather than
 * split across two screens: the user arrives with ONE question — what did I do — and both "finished a
 * todo" and "logged something" answer it. Two screens would ask them to first recall whether the
 * thing was completed or recorded, and that distinction is our implementation detail, not the shape
 * of their memory.
 *
 * The journal was previously invisible in the app entirely: the table has always existed server-side,
 * the agent's log_task has always written to it and the admin console has always read it, but there
 * was no HTTP endpoint — so the login screen advertised "your todo, reminder & journal assistant"
 * over a product with no journal surface at all.
 *
 * The two kinds stay TELLABLE APART on the shared timeline, and by meaning rather than by legend: a
 * completed task is a ✓ with struck-through text (it got ticked off the todo list), an entry is a ·
 * with normally-coloured text and its tags (it was never on that list). What is merged is that they
 * answer the same question, not a claim that they are the same thing.
 *
 * The search wording is deliberately unqualified — "Search", "No match" — with no caveat about only
 * covering loaded pages. Announcing that boundary points the user at an edge while making something
 * simple look unfinished. What makes the plain wording TRUE is that an active search keeps pulling
 * the remaining pages, so "No match" means the archive, not the page. Paging stays for the idle
 * case, where loading everything up front would cost latency nobody asked for; a search is an
 * explicit act, so spending requests on it is fair.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DoneScreen(vm: SecretaryViewModel = viewModel()) {
    val haptics = rememberHaptics(vm)
    LaunchedEffect(Unit) { vm.refreshDone() }

    // 正在编辑/新建的日志。null = 没开;id 为 0 的空条目 = 新建。
    // EN: the journal entry being edited or created. null = closed; a blank entry with id 0 = new.
    var editing by remember { mutableStateOf<JournalDto?>(null) }

    if (!vm.loggedIn) {
        LoginPrompt(
            vm,
            Lang.t(
                "What you have finished — completed todos and journal entries — is archived here.",
                "你做过的事 —— 已完成的待办与日志 —— 会归档在这里。",
            ),
        )
        return
    }

    if (vm.loadingDone && vm.doneTimeline.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val query = vm.doneQuery.trim()
    val shown = vm.doneTimeline
    // 按"事情发生的那天"分组,保持时间线的新→旧顺序。
    // EN: grouped by the day the thing happened, preserving the newest-first order.
    val groups = shown.groupBy { Times.dayLabel(it.at, vm.timezone) }

    Column(Modifier.fillMaxSize()) {
        DoneToolbar(vm, onAdd = { editing = JournalDto() })
        val listState = rememberLazyListState()
        PullToRefreshBox(
            isRefreshing = vm.loadingDone,
            onRefresh = { vm.refreshDone() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            Modifier.fillParentMaxSize().padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                when {
                                    query.isNotEmpty() -> Lang.t("No match", "没有匹配项")
                                    // 空状态顺便说明日志是怎么来的。这一页是日志在 App 里唯一
                                    // 出现的地方,而聊天记一笔是主要的记录方式 —— 不说,用户就
                                    // 只会看到一个空页面,不会知道这里能放什么。
                                    // EN: the empty state also explains where entries come from.
                                    // This screen is the journal's only appearance in the app and
                                    // chatting is the main way to record — unsaid, the user sees an
                                    // empty page and never learns what belongs on it.
                                    vm.doneFilter == SecretaryViewModel.DoneFilter.Journal ->
                                        Lang.t(
                                            "No journal entries yet. Tell me \"I finished the report today\" in chat, or tap + to log one.",
                                            "还没有日志。在聊天里跟我说「今天我写完报告了」,或点 + 手动记一笔。",
                                        )
                                    else -> Lang.t("Nothing done yet", "还没有做过的事")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                groups.forEach { (day, dayItems) ->
                    item(key = "hdr-$day") {
                        Text(
                            day,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .animateItem()
                                .padding(start = 16.dp, top = 12.dp, bottom = 2.dp),
                        )
                    }
                    items(dayItems, key = { it.key }) { item ->
                        when (item) {
                            is SecretaryViewModel.DoneItem.Task ->
                                DoneRow(item.task, vm, haptics, Modifier.animateItem())
                            is SecretaryViewModel.DoneItem.Entry ->
                                JournalRow(
                                    item.entry, vm, haptics, Modifier.animateItem(),
                                    onEdit = { editing = item.entry },
                                )
                        }
                    }
                }
                // 分页尾部。搜索时也显示进度 —— 此时正在自动往前拉页,让用户看到"还在找"而不是
                // 立刻断定没有。
                // EN: the pagination footer. It also shows during a search, which is pulling further
                // pages — so the user sees "still looking" instead of concluding there is nothing.
                if (vm.hasMoreArchive || vm.loadingOlderDone) {
                    item(key = "more") {
                        Box(
                            Modifier.fillMaxWidth().padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (vm.loadingOlderDone) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else if (query.isEmpty()) {
                                Text(
                                    Lang.t("Scroll for more…", "继续下滑加载更多…"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        // 搜索时自动把剩下的页拉完。
        //
        // 这一条让"没有匹配项"这句话为真。界面上刻意不写"只搜了已加载的部分",那么这句断言就必须
        // 覆盖整个归档 —— 否则用户搜一件他确信做过的事却搜不到,而界面又没给他任何线索,那比加一句
        // 限定更糟。
        //
        // 空闲时仍然分页(进页面不预加载全部),因为那笔延迟没人要求;而搜索是一个明确的动作,
        // 为它花几次请求是公平的。每次 hasMoreArchive / loadingOlderDone 变化都会重新触发,于是它
        // 一页一页走到底 —— 两个来源齐步推进,搜索范围对两者同时扩大。
        //
        // EN: while a search is active, pull the remaining pages. This is what makes "No match" a
        // true statement: the UI deliberately carries no "loaded pages only" caveat, so the claim has
        // to cover the whole archive — otherwise someone searches for a thing they know they did,
        // finds nothing, and the UI has given them no clue, which is worse than the caveat would
        // have been. Idle browsing still pages, since loading everything up front costs latency
        // nobody asked for, whereas a search is an explicit act worth spending requests on. Retriggers
        // on each hasMoreArchive / loadingOlderDone change, walking page by page to the end — both
        // sources advance in lockstep, so the search widens over both at once.
        LaunchedEffect(query, vm.hasMoreArchive, vm.loadingOlderDone) {
            if (query.isNotEmpty() && vm.hasMoreArchive && !vm.loadingOlderDone) {
                vm.loadOlderDone()
            }
        }
        // 滚到接近底部就加载下一页。
        // EN: load the next page on approaching the bottom.
        LaunchedEffect(listState, query) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
                .collect { last ->
                    val total = listState.layoutInfo.totalItemsCount
                    if (query.isEmpty() && last != null && total > 0 && last >= total - 3) {
                        vm.loadOlderDone()
                    }
                }
        }
    }

    editing?.let { entry ->
        JournalEditDialog(
            entry = entry,
            vm = vm,
            onDismiss = { editing = null },
        )
    }

    if (vm.clearDonePending) {
        AlertDialog(
            onDismissRequest = { vm.clearDonePending = false },
            title = { Text(Lang.t("Clear completed?", "清空已完成?")) },
            text = {
                Text(
                    // 明说日志不受影响。这一页现在同时显示两类内容,而按钮只清其中一类 ——
                    // 不说清楚,用户会以为整页都会被清掉,于是要么不敢按,要么按了之后以为
                    // 自己的日志也没了。
                    // EN: state that the journal is unaffected. This screen now shows two kinds of
                    // content while the button clears only one; unsaid, the user either avoids the
                    // button or presses it believing their journal went with it.
                    Lang.t(
                        "This permanently deletes every completed task on the server. Journal entries, open todos and reminders are not affected. It cannot be undone.",
                        "这将永久删除服务器上所有已完成的任务。日志、未完成的待办与提醒不受影响。无法恢复。",
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.warn()
                        vm.clearDone()
                    },
                    enabled = !vm.actionBusy,
                ) {
                    Text(Lang.t("Clear", "清空"), color = brandError())
                }
            },
            dismissButton = {
                TextButton(onClick = haptics.clicking { vm.clearDonePending = false }) {
                    Text(Lang.t("Cancel", "取消"))
                }
            },
        )
    }
}

/** 搜索框 + 记一笔 + 清空入口,下面一行筛选。 */
@Composable
private fun DoneToolbar(vm: SecretaryViewModel, onAdd: () -> Unit) {
    val haptics = rememberHaptics(vm)
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = vm.doneQuery,
                onValueChange = { vm.doneQuery = it },
                placeholder = { Text(Lang.t("Search", "搜索")) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (vm.doneQuery.isNotEmpty()) {
                        IconButton(onClick = haptics.clicking { vm.doneQuery = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = Lang.t("Clear", "清空"))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.weight(1f),
            )
            // 手动记一笔。聊天是主要的记录方式,但这里保留一个入口:说一句话要一次服务端 agent
            // 往返(等待、token,以及模型可能改写措辞),而"我做了这件事"不需要任何理解。
            // EN: log one by hand. Chat is the main way to record, but this entry point stays: a
            // sentence costs an agent round trip — latency, tokens, and a chance the model rewords
            // it — while "I did this" needs no interpretation at all.
            IconButton(onClick = haptics.clicking(onAdd)) {
                Icon(Icons.Filled.Add, contentDescription = Lang.t("Log an entry", "记一笔"))
            }
            if (vm.doneTasks.isNotEmpty()) {
                IconButton(onClick = haptics.clicking { vm.clearDonePending = true }) {
                    Icon(
                        Icons.Filled.DeleteSweep,
                        contentDescription = Lang.t("Clear completed", "清空已完成"),
                        tint = brandError(),
                    )
                }
            }
        }
        // 只在两类内容都存在时才显示筛选。只有已完成任务的用户看到一排没有意义的筛选,是拿
        // 一个他还没用到的功能占掉屏幕 —— 而日志为空时的引导文字放在空状态里,那里更该说。
        // EN: the filter appears only when both kinds exist. A user with completed tasks and no
        // entries would be looking at a meaningless row of chips — screen space spent on a feature
        // they have not used — and the "what is a journal" nudge belongs in the empty state, which is
        // where it is.
        if (vm.journal.isNotEmpty() && vm.doneTasks.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChoice(vm, SecretaryViewModel.DoneFilter.All, Lang.t("All", "全部"))
                FilterChoice(vm, SecretaryViewModel.DoneFilter.Tasks, Lang.t("Completed", "已完成"))
                FilterChoice(vm, SecretaryViewModel.DoneFilter.Journal, Lang.t("Journal", "日志"))
            }
        }
    }
}

@Composable
private fun FilterChoice(
    vm: SecretaryViewModel,
    which: SecretaryViewModel.DoneFilter,
    label: String,
) {
    val haptics = rememberHaptics(vm)
    FilterChip(
        selected = vm.doneFilter == which,
        onClick = haptics.selecting { vm.doneFilter = which },
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
    )
}

/** 一条已完成任务:完成时刻 + 划掉的内容 + 删除。 */
@Composable
private fun DoneRow(
    t: TaskDto,
    vm: SecretaryViewModel,
    haptics: Haptics,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 分组头已经给出日期,这里只留时刻。
            // EN: the group header carries the date, so only the time of day is left here.
            Text(
                "✓ " + Times.timeOfDay(t.completedAt, vm.timezone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(56.dp),
            )
            Text(
                t.content,
                textDecoration = TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                haptics.warn()
                vm.deleteTask(t, fromDone = true)
            }) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = Lang.t("Delete", "删除"),
                    tint = brandError(),
                )
            }
        }
    }
}

/**
 * 一条日志:发生时刻 + 正文 + 标签 + 删除;点一下可以改。
 *
 * 正文**不划掉**,和已完成任务区分开:划掉线的意思是"这件事已经从待办里勾掉了",而日志从来
 * 就不在待办里。同样地它用的是 onSurface 而不是 onSurfaceVariant —— 已完成任务是被归档的
 * 旧事项,日志是一条记录本身,它就是这一页的正文内容。
 *
 * EN: one journal entry — when it happened, the text, its tags, delete; tap to edit. The text is
 * NOT struck through, which is what separates it visually from a completed task: a strike-through
 * means "this got ticked off the todo list", and an entry was never on that list. For the same
 * reason it uses onSurface rather than onSurfaceVariant — a completed task is an archived old item,
 * whereas an entry is the record itself, and it is this screen's actual content.
 */
@Composable
private fun JournalRow(
    e: JournalDto,
    vm: SecretaryViewModel,
    haptics: Haptics,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit,
) {
    Card(
        onClick = haptics.clicking(onEdit),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "· " + Times.timeOfDay(e.occurredAt, vm.timezone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.width(56.dp),
            )
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(e.content, color = MaterialTheme.colorScheme.onSurface)
                if (e.tags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        e.tags.forEach { tag ->
                            AssistChip(
                                // 标签是分类标记,不是按钮 —— 点它没有动作,所以给一个明确的
                                // 空 onClick 而不是假装可交互。
                                // EN: a tag is a marker, not a button — tapping it does nothing, so
                                // the no-op is explicit rather than pretending to be interactive.
                                onClick = {},
                                label = {
                                    Text(tag, style = MaterialTheme.typography.labelSmall)
                                },
                                colors = AssistChipDefaults.assistChipColors(
                                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                ),
                                border = null,
                            )
                        }
                    }
                }
            }
            IconButton(onClick = {
                haptics.warn()
                vm.deleteJournal(e)
            }) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = Lang.t("Delete", "删除"),
                    tint = brandError(),
                )
            }
        }
    }
}

/**
 * 记一笔 / 改一笔的对话框。
 *
 * 标签用一个逗号/空格分隔的输入框而不是一套标签选择器:目前标签只有 agent 会生成,用户手动加的
 * 是少数情况,为它做一整套选择 UI 是在一个还没被证明有人用的功能上花预算。已有的标签作为提示
 * 显示出来,方便复用而不是每次重新拼写。
 *
 * EN: the log/edit dialog. Tags are one comma-or-space separated field rather than a tag picker:
 * today only the agent generates tags and adding them by hand is the minority case, so a full picker
 * would be budget spent on a feature nobody has been shown to use. Existing tags are displayed as a
 * hint so they can be reused rather than re-spelled each time.
 */
@Composable
private fun JournalEditDialog(
    entry: JournalDto,
    vm: SecretaryViewModel,
    onDismiss: () -> Unit,
) {
    val haptics = rememberHaptics(vm)
    val isNew = entry.id == 0L
    var text by remember(entry.id) { mutableStateOf(entry.content) }
    var tagText by remember(entry.id) { mutableStateOf(entry.tags.joinToString(" ")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isNew) Lang.t("Log an entry", "记一笔")
                else Lang.t("Edit entry", "修改日志"),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = {
                        Text(Lang.t("What did you do?", "你做了什么?"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tagText,
                    onValueChange = { tagText = it },
                    label = { Text(Lang.t("Tags (optional)", "标签(可选)")) },
                    placeholder = { Text(Lang.t("work study", "工作 学习")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val known = vm.journalTags
                if (known.isNotEmpty()) {
                    Text(
                        Lang.t("Used before: ", "用过的标签:") + known.take(8).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isNew) {
                    // 手动新建落在"现在"。回填过去的时刻交给聊天(「昨天下午我做了X」),因为在
                    // 对话框里塞一个日期+时间选择器,是为一个少数情况把常见情况变复杂。
                    // EN: a manual entry lands at "now". Backdating is left to chat ("yesterday
                    // afternoon I did X"), because putting a date-and-time picker in this dialog
                    // complicates the common case for the sake of the rare one.
                    Text(
                        Lang.t(
                            "Recorded as now. For something you did earlier, just tell me in chat — \"yesterday afternoon I finished X\".",
                            "会记在现在。要补记更早的事,在聊天里说一句就行 —— 「昨天下午我做完了X」。",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    haptics.confirm()
                    val tags = tagText.split(',', ' ', '、')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (isNew) vm.addJournal(text, tags) else vm.saveJournal(entry, text, tags)
                    onDismiss()
                },
                enabled = text.isNotBlank() && !vm.actionBusy,
            ) {
                Text(if (isNew) Lang.t("Log", "记录") else Lang.t("Save", "保存"))
            }
        },
        dismissButton = {
            TextButton(onClick = haptics.clicking(onDismiss)) {
                Text(Lang.t("Cancel", "取消"))
            }
        },
    )
}
