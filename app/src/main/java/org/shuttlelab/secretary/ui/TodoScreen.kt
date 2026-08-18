package org.shuttlelab.secretary.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.CronSchedule
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.TaskDto
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.ui.theme.brandError
import org.shuttlelab.secretary.ui.theme.brandPrimary

/**
 * 待办页:提醒时间 + 内容,右滑完成、左滑删除,点整行编辑。已提醒过的一次性任务与
 * 纯待办各自单独成组。
 *
 * EN: Todo list — reminder time and content; swipe right to complete, left to delete, tap
 * the row to edit. Fired one-off reminders and plain todos each get their own section.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TodoScreen(vm: SecretaryViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.refreshTasks() }

    val haptics = rememberHaptics(vm)
    // 待删除的任务(非空即弹确认框)。状态提在**屏幕**这一层,不在行里 —— 行是 LazyColumn 的 item,
    // 滚出视口就会被销毁,连带把对话框销毁掉;而 refreshTasks / 下拉刷新都可能在对话框开着的时候把
    // 那一行从数据里移除。提到屏幕层之后,对话框持有的是一份 TaskDto 快照,与那一行的存亡无关。
    // 也不放进 ViewModel:触发点和对话框都在本文件里,局部 remember 是更小的面 —— 而且它会随着切换
    // 标签页被销毁,正是想要的行为(VM 里的状态还得记着在登出/切页时清掉,否则回到本页对话框会重现)。
    // EN: the task awaiting deletion (non-null raises the dialog). The state lives at SCREEN level, not
    // in the row: a row is a LazyColumn item, disposed the moment it scrolls out of the viewport, taking
    // the dialog with it — and refreshTasks / pull-to-refresh can remove that row from the data while
    // the dialog is open. Hoisted here, the dialog holds a TaskDto snapshot and is independent of the
    // row's lifetime. Not in the ViewModel either: trigger and dialog both live in this file, so a local
    // remember is the smaller surface — and it dies with the tab, which is what we want (VM state would
    // additionally need clearing on logout/navigation or the dialog would reappear on return).
    var pendingDelete by remember { mutableStateOf<TaskDto?>(null) }

    // 三组:带提醒时间 / 已提醒过的一次性任务 / 纯待办。
    // EN: three groups — with reminder time / already-reminded one-offs / plain.
    val withTime = vm.tasks.filter { it.remindNextAt.isNotBlank() }
    val reminded = vm.tasks.filter { it.remindNextAt.isBlank() && it.reminded && it.cron.isBlank() }
    val plain = vm.tasks.filter { it.remindNextAt.isBlank() && !(it.reminded && it.cron.isBlank()) }

    if (!vm.loggedIn) {
        LoginPrompt(
            vm,
            Lang.t(
                "Your open todos and upcoming reminders appear here.",
                "这里会列出未完成的待办和即将到来的提醒。",
            ),
        )
        return
    }

    // 首次加载(还没有任何数据)用居中转圈;之后一律走下拉刷新的指示器。
    // EN: a centred spinner for the very first load with no data yet; after that the
    // pull-to-refresh indicator carries all refresh feedback.
    if (vm.loadingTasks && vm.tasks.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    // 下拉刷新。这里原来完全没有手动刷新的入口 —— 列表只在切到本页时自动拉一次,所以
    // 在别处(Telegram、另一台设备)改了任务之后,用户唯一能想到的办法是切走再切回来。
    // 空列表也留在 LazyColumn 里而不是提前 return:下拉手势要靠可滚动容器的嵌套滚动才
    // 触发,而"列表是空的"恰恰是最想下拉重试的时候。
    // EN: pull to refresh. There was no manual refresh at all — the list auto-fetched
    // only when the tab was opened, so after a change made elsewhere (Telegram, another
    // device) the only discoverable move was switching tabs away and back. The empty
    // state stays inside the LazyColumn rather than returning early: the pull gesture
    // needs a scrollable container's nested scroll, and an empty list is exactly when
    // someone wants to pull to retry.
    Column(Modifier.fillMaxSize()) {
        // 离线横幅。必须**同时**说明"这是缓存"和"最后同步于何时" —— 少了后者用户无法判断
        // 这份列表还值不值得信。下拉即可重试。
        // EN: the offline banner. It has to say both "this is cached" AND when it was last
        // synced: without the timestamp there is no way to judge whether the list is still
        // worth trusting. Pulling down retries.
        if (vm.tasksOffline) {
            OfflineBanner(vm)
        }
        PullToRefreshBox(
            isRefreshing = vm.loadingTasks,
            onRefresh = { vm.refreshTasks() },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            Modifier.fillMaxSize().padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (vm.tasks.isEmpty()) {
                item(key = "empty") {
                    Box(
                        Modifier.fillParentMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            Lang.t(
                                "No todos yet. Just tell the assistant in Chat, e.g. \"remind me tomorrow 3pm\".",
                                "没有待办。去聊天里说一声就行,比如「提醒我明天下午3点交报告」。",
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            items(withTime, key = { it.id }) { t ->
                TodoRow(t, vm, Times.format(t.remindNextAt, vm.timezone),
                    onRequestDelete = { pendingDelete = t }, modifier = Modifier.animateItem())
            }

            if (reminded.isNotEmpty()) {
                item(key = "hdr-reminded") {
                    Text(
                        Lang.t("Reminded", "已提醒"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier
                            .animateItem()
                            .padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(reminded, key = { it.id }) { t ->
                    TodoRow(t, vm, "⏰ " + Lang.t("reminded", "已提醒"),
                        onRequestDelete = { pendingDelete = t }, modifier = Modifier.animateItem())
                }
            }

            if (plain.isNotEmpty()) {
                item(key = "hdr-plain") {
                    Text(
                        Lang.t("No reminder", "无提醒"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .animateItem()
                            .padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(plain, key = { it.id }) { t ->
                    TodoRow(t, vm, "", isPlain = true,
                        onRequestDelete = { pendingDelete = t }, modifier = Modifier.animateItem())
                }
            }
        }
        }
    }

    // 删除确认。左滑不再直接删 —— 它先让行弹回、再由这里点名问一次。
    //
    // 之前删除毫无阻拦,靠事后一条带「撤销」的提示条兜底,而那条提示条**没人看得见**(要等服务端往返
    // 之后才出现,位置还压在底部标签栏上)。所以安全网从"事后可撤销"换成了"事前问一次",而问的时候
    // **必须念出任务内容** —— 在一个长列表里滚动误触发的那一下,用户根本不知道自己碰到的是哪一行。
    //
    // EN: the delete confirmation. A left swipe no longer deletes — it springs the row back and this
    // names the task first. Deletion used to be unguarded, with an after-the-fact "Undo" snackbar as the
    // net, and that snackbar was invisible in practice (emitted only after the server round trip, and
    // drawn on top of the bottom tab bar). So the net moved from undoable-afterwards to asked-beforehand,
    // and the asking MUST quote the task: after an accidental swipe while scrolling a long list, the user
    // has no idea which row they caught.
    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(Lang.t("Delete this task?", "删除这个任务?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        task.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(Lang.t("This cannot be undone.", "此操作不可恢复。"))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.warn()
                    pendingDelete = null
                    vm.deleteTask(task, fromDone = false)
                }) { Text(Lang.t("Delete", "删除"), color = brandError()) }
            },
            dismissButton = {
                TextButton(onClick = haptics.clicking { pendingDelete = null }) {
                    Text(Lang.t("Cancel", "取消"))
                }
            },
        )
    }
}

/**
 * 离线提示条。
 * EN: the offline notice.
 */
@Composable
private fun OfflineBanner(vm: SecretaryViewModel) {
    val at = vm.tasksCachedAt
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
                Lang.t("Offline — read only. Last synced ", "离线数据 · 只读。最后同步于 ") +
                    (if (at.isBlank()) Lang.t("unknown", "未知") else Times.format(at, vm.timezone)),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/**
 * 一条任务。左右滑动是操作的主路径:右滑完成、左滑删除,滑动方向对应的动作在背景上显示,
 * 松手前就能看清将要发生什么。
 *
 * 卡片里原来有一整行「编辑 / 完成」文字按钮,把每条任务撑高了近一半 —— 而「编辑」和点整张
 * 卡片是同一件事,纯属重复。现在编辑靠点卡片,完成既可以右滑、也可以点右侧那个勾(滑动
 * 是加速器,不能是**唯一**入口:它不可见,不发现就等于没有)。删除只在滑动上,因为列表里天天要用的
 * 是"完成"、不是"删除" —— 而左滑**不会直接删**:它先让行弹回,再弹一个点名任务的确认框。
 * 安全网从"事后可撤销"换成了"事前问一次",因为那条带撤销的提示条实际上没人看得见(它要等服务端往返
 * 之后才出现,位置还压在底部标签栏上面)。
 *
 * EN: one task. Swiping is the primary path for actions — right to complete, left to
 * delete, with the pending action shown on the background so it is clear before letting go.
 *
 * The card used to carry a whole row of "Edit / Done" text buttons, which made every task
 * nearly half again as tall — and "Edit" did the same thing as tapping the card, so it was
 * pure duplication. Editing is now the card tap, while completing is both a right swipe and
 * a check button on the row: a swipe is an accelerator and must not be the ONLY way in,
 * since it is invisible and therefore nonexistent to anyone who never discovers it. Delete lives on the
 * swipe alone because the thing people reach for daily in a list is "done", not "delete" — and the left
 * swipe does NOT delete outright: it springs the row back and raises a confirmation naming the task.
 * The safety net moved from undoable-afterwards to asked-beforehand, because that Undo snackbar was
 * invisible in practice (emitted only after the server round trip, and drawn over the bottom tab bar).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TodoRow(
    t: TaskDto,
    vm: SecretaryViewModel,
    timeLabel: String,
    isPlain: Boolean = false,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics(vm)
    // 离线只读:编辑入口关掉,并说明原因 —— 静默禁用会让用户以为界面卡了。
    // EN: read-only while offline. The edit route is closed and says why; silently disabling it
    // would read as a frozen UI.
    val readOnly = vm.tasksOffline
    val open = {
        haptics.tap()
        if (readOnly) {
            vm.showMessage(
                Lang.t(
                    "Offline — pull down to sync before editing.",
                    "离线状态 —— 请先下拉同步再编辑。",
                ),
            )
        } else {
            vm.editingTask = t
            vm.navigate(SecretaryViewModel.Screen.TaskEdit)
        }
    }
    // rememberSwipeToDismissBoxState 内部是 rememberSaveable,它的 lambda 只在第一次组合时被捕获。
    // 用 rememberUpdatedState 包一层,否则这一行被回收复用给另一条任务之后,删除请求还会指向旧的那条。
    // EN: rememberSwipeToDismissBoxState is rememberSaveable-backed, so its lambda is captured on first
    // composition only. rememberUpdatedState keeps it current; without it, once this row slot is recycled
    // for a different task the delete request would still point at the old one.
    val requestDelete by rememberUpdatedState(onRequestDelete)
    val dismissState = rememberSwipeToDismissBoxState(
        // 阈值给到 40%:提醒列表是一个会被反复滚动的界面,默认的 50% 之下太容易在滚动时
        // 误触发一次删除。
        // EN: a 40% threshold. This is a list people scroll through repeatedly, and much
        // below the default 50% makes an accidental delete easy while scrolling.
        positionalThreshold = { distance -> distance * 0.4f },
        // 左滑(删除)方向**否决**这次状态变更:只弹确认框,不让状态真的走到 EndToStart。
        //
        // 为什么用 confirmValueChange 而不是"照旧删除再 reset()":否决之后,AnchoredDraggable 的 settle
        // 会带着当前的甩动速度把行**回弹**到 Settled —— 这正是想要的"弹回",而且用的是平台自己的动效。
        // 走 reset() 那条路,currentValue 会先真的变成 EndToStart,也就是行先整条划出屏幕、然后再被动画
        // 拉回来,用户在对话框出现之前会看到这一下多余的往返;更糟的是那里有个卡死态:reset() 是个挂起
        // 动画,期间再滑一次会取消它,而 LaunchedEffect 是按 currentValue 取键的(仍是 EndToStart),不会
        // 重新触发,于是留下一个半开的行。否决从一开始就不进入那个状态。
        //
        // `else -> true` 是承重的:anchoredDrag 结束时要靠 confirmValueChange(closest) 返回 true 才会把
        // currentValue 落到 Settled。无条件返回 false 会连"回弹落位"和右滑完成一起弄坏。
        //
        // EN: veto the state change in the left (delete) direction — raise the dialog and never actually
        // let the state reach EndToStart. Why confirmValueChange rather than "delete as before, then
        // reset()": on a veto, AnchoredDraggable's settle animates the row BACK to Settled carrying the
        // current fling velocity, which is exactly the spring-back we want, using the platform's own
        // spec. Via reset(), currentValue first genuinely becomes EndToStart — the row slides fully off
        // screen and is then animated back, a visible round trip before the dialog even appears. Worse,
        // that route has a stuck state: reset() is a suspending animation, a second swipe during it
        // cancels the animation, and LaunchedEffect keyed on currentValue (still EndToStart) will not
        // re-fire, leaving a half-open row. A veto never enters that state.
        // The `else -> true` is load-bearing: when anchoredDrag finishes it only commits currentValue to
        // Settled if confirmValueChange(closest) returns true. Returning false unconditionally would
        // break both the spring-back settling and the right-swipe complete.
        confirmValueChange = { target ->
            if (target == SwipeToDismissBoxValue.EndToStart) {
                haptics.warn()
                requestDelete()
                false
            } else {
                true
            }
        },
    )
    // 右滑完成后执行动作,并把开关复位 —— 行不会自己消失(乐观更新会把它从数据里移除),
    // 所以必须显式 reset,否则回滚时会留下一个已划开的空壳。
    // 删除方向不会走到这里:它在 confirmValueChange 里就被否决了,状态从未离开 Settled。
    // EN: run the action once a right swipe settles, then reset. The row does not remove itself (the
    // optimistic update takes it out of the data), so an explicit reset is required or a rollback would
    // leave a swiped-open shell behind. The delete direction never reaches here — it is vetoed in
    // confirmValueChange and the state never leaves Settled.
    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                haptics.confirm()
                vm.completeTask(t)
                dismissState.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> Unit // vetoed above; unreachable
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }
    // 越过阈值的那一下 —— 手指还没抬起。它回答的是"现在松手会不会执行",所以必须早于动作。
    // EN: the moment the threshold is crossed, while the finger is still down. It answers
    // "will letting go do it?", so it has to precede the action rather than follow it.
    val past = dismissState.targetValue != SwipeToDismissBoxValue.Settled
    LaunchedEffect(past) { if (past) haptics.threshold() }

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier.padding(horizontal = 12.dp),
        backgroundContent = { SwipeBackground(dismissState.dismissDirection) },
        enableDismissFromStartToEnd = !readOnly,
        enableDismissFromEndToStart = !readOnly,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isPlain) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = open)
                    .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (timeLabel.isNotBlank()) {
                        // 循环任务带一个循环图标和它的规则。
                        //
                        // 少了这个,一条每天都会响的任务和一条一次性提醒在列表里**看起来完全一样** ——
                        // 两者都只显示下一次触发的日期时间。而这两件事对用户的意义完全不同:勾掉一次性
                        // 的那条是"这事办完了",勾掉循环的那条只是"今天这次办完了"。看不出区别,就没法
                        // 判断勾下去会发生什么。
                        //
                        // 规则文字和下次时间并列显示,而不是取代它:两者都要 —— 规则回答"多久响一次",
                        // 下次时间回答"下一次是什么时候",而循环任务同样会被问到第二个问题。
                        //
                        // EN: a recurring task carries a repeat icon and its rule. Without it, a task
                        // that rings every day and a one-off reminder look IDENTICAL in the list — both
                        // show only the next fire date and time. Yet they mean different things to the
                        // user: ticking the one-off says "this is finished", ticking the recurring one
                        // says only "today's is finished". Unable to see the difference, they cannot
                        // judge what ticking it will do. The rule sits ALONGSIDE the next time rather
                        // than replacing it, because both facts are wanted: the rule answers "how often",
                        // the next time answers "when next", and a recurring task gets asked that too.
                        val rule = if (t.cron.isBlank()) ""
                        else CronSchedule.describe(t.cron, Lang.current == "zh")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (t.cron.isNotBlank()) {
                                Icon(
                                    Icons.Filled.Repeat,
                                    contentDescription = Lang.t("Recurring", "循环"),
                                    tint = brandPrimary(),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                // 规则描述不出来时(agent 可能写出本 App 生成不了的 cron)退回到只显示
                                // 下次时间 —— 图标已经把"这是循环任务"说清楚了。
                                // EN: when the rule cannot be described (the agent can write cron shapes
                                // this app never generates), fall back to the next time alone — the icon
                                // has already established that it recurs.
                                if (rule.isNotBlank()) "$rule · $timeLabel" else timeLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = brandPrimary(),
                            )
                        }
                    }
                    Text(
                        t.content,
                        style = if (isPlain) MaterialTheme.typography.bodyMedium
                        else MaterialTheme.typography.titleMedium,
                        color = if (isPlain) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
                // 完成。不按 actionBusy 置灰:完成是乐观更新、立刻见效,而 actionBusy 反映的
                // 是别的操作(保存任务、清空聊天)在进行 —— 拿它禁用这里等于让互不相关的操作
                // 互相阻塞,正是"点下去像卡住"的一部分。
                // EN: complete. Not greyed out by actionBusy: completing is optimistic and
                // instant, while actionBusy tracks unrelated work (saving a task, clearing
                // chat); gating on it let unrelated operations block each other, which was
                // part of why a tap felt stuck.
                IconButton(
                    onClick = {
                        haptics.confirm()
                        vm.completeTask(t)
                    },
                    enabled = !readOnly,
                ) {
                    Icon(
                        Icons.Filled.CheckCircleOutline,
                        contentDescription = Lang.t("Done", "完成"),
                        tint = brandPrimary(),
                    )
                }
            }
        }
    }
}

/**
 * 滑动时露出的背景:图标与颜色说明松手会发生什么。没有它,滑动就是一次盲赌。
 * EN: the background revealed while swiping — icon and colour state what letting go will
 * do. Without it a swipe is a blind bet.
 */
@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue) {
    val complete = direction == SwipeToDismissBoxValue.StartToEnd
    val bg = when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
        SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
        SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.surface
    }
    if (direction == SwipeToDismissBoxValue.Settled) {
        Box(Modifier.fillMaxSize())
        return
    }
    Row(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .padding(horizontal = 20.dp),
        horizontalArrangement = if (complete) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (complete) Icons.Filled.CheckCircleOutline else Icons.Filled.Delete,
            contentDescription = null,
            tint = if (complete) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(
            "  " + if (complete) Lang.t("Done", "完成") else Lang.t("Delete", "删除"),
            style = MaterialTheme.typography.labelLarge,
            color = if (complete) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}
