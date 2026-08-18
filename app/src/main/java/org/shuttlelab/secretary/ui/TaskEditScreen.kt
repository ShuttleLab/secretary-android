package org.shuttlelab.secretary.ui

import android.widget.NumberPicker
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.shuttlelab.secretary.data.CronSchedule
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.TaskDto
import org.shuttlelab.secretary.data.TaskForm
import org.shuttlelab.secretary.data.Times
import org.shuttlelab.secretary.ui.theme.brandError

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditScreen(vm: SecretaryViewModel = viewModel()) {
    val task = vm.editingTask
    val haptics = rememberHaptics(vm)
    val tz = Times.tzOrDefault(vm.timezone)
    var content by remember { mutableStateOf(task?.content ?: "") }

    // 提醒开关:关掉=纯待办。
    var hasReminder by remember {
        mutableStateOf(task == null || task.remindNextAt.isNotBlank() || task.cron.isNotBlank())
    }
    // 循环提醒开关(在提醒设置最上面)。
    var recurring by remember { mutableStateOf(task?.cron?.isNotBlank() == true) }

    // 时间(hour/minute 为本地时区墙上时间)。
    val initTime = remember {
        if (task?.cron?.isNotBlank() == true) {
            // 循环任务:时间取自 cron 的分/时。
            val f = task.cron.split(Regex("\\s+"))
            val h = f.getOrNull(1)?.toIntOrNull() ?: 9
            val m = f.getOrNull(0)?.toIntOrNull() ?: 0
            LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59))
        } else {
            Times.toLocal(task?.remindNextAt ?: "", vm.timezone)?.toLocalTime() ?: LocalTime.of(9, 0)
        }
    }
    var hour by remember { mutableStateOf(initTime.hour) }
    var minute by remember { mutableStateOf(initTime.minute) }

    // 一次性任务的日期(默认明天)。
    val initDate = remember {
        Times.toLocal(task?.remindNextAt ?: "", vm.timezone)?.toLocalDate() ?: LocalDate.now().plusDays(1)
    }
    var dateEpochDay by remember { mutableLongStateOf(initDate.toEpochDay()) }

    // 这条任务的循环规则是不是编辑器能表达的那一种。不是的话(每月某日、每年某月、每 N 分钟……)
    // 就**不显示星期选择器**,并原样保留原表达式 —— 见 CronSchedule.isWeekdaySchedule:
    // 打开一条「每月1号」的任务再按保存,原来会把它悄悄改成「每天」。
    // EN: whether this task's recurrence is a shape the editor can express. If not (monthly, yearly,
    // every N minutes…) the weekday picker is not shown and the original expression is preserved —
    // see CronSchedule.isWeekdaySchedule: opening a "1st of each month" task and pressing Save used to
    // silently turn it into "every day".
    val cronEditable = remember {
        task?.cron.isNullOrBlank() || CronSchedule.isWeekdaySchedule(task!!.cron)
    }

    // 循环任务的星期集合(编辑时从 cron 反解)。
    val initDays = remember {
        if (task?.cron?.isNotBlank() == true) {
            val f = task.cron.split(Regex("\\s+"))
            CronSchedule.parseCronDow(f.getOrNull(4) ?: "") ?: emptySet()
        } else emptySet()
    }
    var weekdays by remember { mutableStateOf(initDays) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val selectedDate: LocalDate = LocalDate.ofEpochDay(dateEpochDay)
    val canSave = content.isNotBlank() &&
        (!hasReminder || !recurring || !cronEditable || weekdays.isNotEmpty())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (task == null) Lang.t("New task", "新建任务") else Lang.t("Edit task", "编辑任务")) },
                navigationIcon = {
                    IconButton(onClick = haptics.clicking { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = Lang.t("Back", "返回"))
                    }
                },
            )
        },
    ) { inner ->
        Column(
            Modifier.padding(inner).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text(Lang.t("Content", "内容")) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )

            // 提醒开关。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Lang.t("Reminder", "提醒"), modifier = Modifier.weight(1f))
                Switch(
                    checked = hasReminder,
                    onCheckedChange = {
                        haptics.toggle(it)
                        hasReminder = it
                        if (!it) recurring = false
                    },
                )
            }

            if (hasReminder) {
                // 循环提醒开关:最上面;打开后只需要调时间 + 选星期。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Lang.t("Recurring", "循环提醒"), modifier = Modifier.weight(1f))
                    Switch(
                        checked = recurring,
                        onCheckedChange = {
                            haptics.toggle(it)
                            recurring = it
                            if (!it) weekdays = emptySet()
                        },
                    )
                }

                if (!recurring) {
                    // 一次性:日期、时间两行分开设置。
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = selectedDate.toString(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(Lang.t("Date", "日期")) },
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = haptics.clicking { showDatePicker = true }) { Text(Lang.t("Pick", "选择")) }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = String.format("%02d:%02d", hour, minute),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(Lang.t("Time", "时间")) },
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = haptics.clicking { showTimePicker = true }) { Text(Lang.t("Pick", "选择")) }
                    }
                } else if (!cronEditable) {
                    // 规则改不了,时刻也就改不了:时刻是那条表达式的一部分,单独回写它需要重建整个
                    // 表达式,而重建正是会毁掉它的那一步。
                    // EN: if the rule cannot be edited neither can its time — the time is part of that
                    // expression, and writing it back alone means rebuilding the whole thing, which is
                    // the very step that destroys it.
                } else {
                    // 循环:只调时间,不显示日期。
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = String.format("%02d:%02d", hour, minute),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(Lang.t("Time", "时间")) },
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = haptics.clicking { showTimePicker = true }) { Text(Lang.t("Pick", "选择")) }
                    }
                    if (cronEditable) {
                        WeekdayPicker(
                            days = weekdays,
                            hour = hour,
                            minute = minute,
                            haptics = haptics,
                            onChange = { weekdays = it },
                        )
                    } else {
                        // 认不出来的循环规则:如实显示它,并说明这里改不了 —— 正文仍然可以改。
                        // 给出原始表达式而不是含糊地说"复杂规则":用户至少能看懂自己设的是什么,
                        // 也知道要改的话得回聊天里说一句。
                        // EN: an unrecognised recurrence: show it honestly and say it cannot be changed
                        // here — the text still can. The raw expression is given rather than a vague
                        // "complex rule", so the user can at least read what they set and knows that
                        // changing it means saying so in chat.
                        Text(
                            Lang.t("Repeats on a schedule this screen cannot edit:", "循环规则(本页无法编辑):"),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Text(
                            task?.cron ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        Text(
                            Lang.t(
                                "Saving keeps it unchanged. To change it, tell me in chat — \"remind me on the 1st of every month at 9am\".",
                                "保存不会改动它。要修改就在聊天里说一句 —— 「每月1号早上9点提醒我」。",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 快捷时间。只在"一次性提醒"下出现。
            //
            // 这一行原来叫「推迟提醒」,而且是**直接调服务端**的:点一下立刻写入新的提醒时间。放在
            // 一个"改完再保存"的界面里,那是两条互相冲突的写入路径 —— 点完「+10 分钟」再点「保存」,
            // 保存会拿上面时间选择器里那个**没变过**的旧时间把刚才的推迟覆盖掉。这不是理论风险,
            // 是这个页面必然的行为。
            //
            // 而且"在编辑页推迟提醒"本身就是重复的:推迟该发生在提醒**响的时候**,通知栏上已经有
            // 「稍后提醒」的 10 分钟 / 1 小时两个动作,聊天里说「过二十分钟再提醒我」也可以。而在编辑页
            // 里,正上方就是一个能设任意时刻的时间选择器,它严格更强。
            //
            // 所以这一行改成**纯本地的时间快捷方式**:它只改上面的日期与时间,和其它字段一样等「保存」
            // 一起生效。冲突没有了,而"少点几下选择器"这点便利留下了。
            //
            // 循环任务下不显示:循环只有"时刻"没有"日期",而「+10 分钟」「明早9点」在那里的意思会变成
            // "把每天的提醒时刻改掉",那是另一件事,不该用同一排按钮表达。
            //
            // EN: quick times, shown only for a one-off reminder.
            //
            // This row used to be labelled "snooze" and called the SERVER directly: one tap wrote a new
            // reminder time immediately. On an edit-then-save screen that is two conflicting write
            // paths — tap "+10 min", then tap Save, and Save overwrites the snooze with the UNCHANGED
            // old time still sitting in the picker above. Not a theoretical risk; it is what this
            // screen necessarily did.
            //
            // Snoozing from the editor was also duplicate: postponing belongs at the moment the
            // reminder RINGS, and the notification already carries 10-minute and 1-hour snooze actions,
            // while chat handles "remind me again in twenty minutes". In the editor, the time picker
            // directly above sets any instant at all, which is strictly more capable.
            //
            // So the row is now purely local time shortcuts: they move the date and time above and
            // take effect with Save like every other field. The conflict is gone and the convenience —
            // fewer taps than the picker — is kept.
            //
            // Hidden for a recurring task: recurrence has a time-of-day but no date, so "+10 min" or
            // "tomorrow 9am" would there mean "change the daily reminder's time", which is a different
            // act and should not share these buttons.
            if (hasReminder && !recurring) {
                QuickTimeRow(vm) { d, h, m ->
                    dateEpochDay = d
                    hour = h
                    minute = m
                }
            }

            Button(
                onClick = {
                    haptics.confirm()
                    val form = buildForm(
                        task, content, hasReminder, recurring, cronEditable,
                        dateEpochDay, hour, minute, weekdays, tz,
                    )
                    vm.saveTask(form, task?.id)
                },
                enabled = canSave && !vm.actionBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (vm.actionBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(" " + Lang.t("Saving…", "保存中…"))
                } else {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Text(if (task == null) " " + Lang.t("Create", "创建") else " " + Lang.t("Save", "保存"))
                }
            }

            if (task != null) {
                Button(
                    onClick = haptics.clicking { showDeleteConfirm = true },
                    enabled = !vm.actionBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(Lang.t("Delete", "删除"))
                }
            }

        }
    }

    // 删除确认。
    if (showDeleteConfirm && task != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(Lang.t("Delete this task?", "删除这个任务?")) },
            text = { Text(Lang.t("This cannot be undone.", "此操作不可恢复。")) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.warn()
                    showDeleteConfirm = false
                    vm.deleteTask(task, fromDone = false)
                }) { Text(Lang.t("Delete", "删除"), color = brandError()) }
            },
            dismissButton = {
                TextButton(onClick = haptics.clicking { showDeleteConfirm = false }) { Text(Lang.t("Cancel", "取消")) }
            },
        )
    }

    if (showDatePicker) {
        val millis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = rememberDatePickerState(initialSelectedDateMillis = millis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    picker.selectedDateMillis?.let { m ->
                        // selectedDateMillis 是 UTC 零点语义:必须按 UTC 取日期,
                        // 用用户时区反解会在负时区(美洲/欧洲)提前一天。
                        dateEpochDay = Instant.ofEpochMilli(m).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    }
                    showDatePicker = false
                }) { Text(Lang.t("OK", "确定")) }
            },
            dismissButton = { TextButton(onClick = haptics.clicking { showDatePicker = false }) { Text(Lang.t("Cancel", "取消")) } },
        ) { DatePicker(state = picker) }
    }

    if (showTimePicker) {
        WheelTimePicker(
            hour = hour,
            minute = minute,
            pickerHaptics = haptics,
            onConfirm = { h, m ->
                hour = h
                minute = m
                showTimePicker = false
            },
            onDismiss = { showTimePicker = false },
        )
    }
}

/**
 * iOS 闹钟式滚轮时间选择:两个 NumberPicker(时/分)上下滑动。
 * 字号与文字颜色按主题显式设置(默认颜色在深色主题下看不清)。
 * EN: iOS-style wheel time picker — two NumberPickers (hour/minute) with
 * explicit size/color from the theme (the default is unreadable in dark).
 */
@Composable
private fun WheelTimePicker(
    hour: Int,
    minute: Int,
    // 传句柄而不是 vm:这个选择器不依赖任何业务状态,保持它与 ViewModel 无关,让"开关生效"
    // 仍然只有 rememberHaptics 一个来源。
    // EN: the handle is passed rather than a vm — this picker depends on no business state, so
    // keeping it VM-free leaves rememberHaptics as the single source for honouring the setting.
    pickerHaptics: Haptics,
    onConfirm: (h: Int, m: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var h by remember { mutableStateOf(hour) }
    var m by remember { mutableStateOf(minute) }
    val pickerColor = MaterialTheme.colorScheme.onSurface
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Lang.t("Time", "时间")) },
        text = {
            Row(
                Modifier.fillMaxWidth().height(220.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                @Composable
                fun wheel(min: Int, max: Int, start: Int, onChange: (Int) -> Unit) = AndroidView(
                    factory = { ctx ->
                        NumberPicker(ctx).apply {
                            this.minValue = min
                            this.maxValue = max
                            value = start
                            wrapSelectorWheel = true
                            textSize = 52f
                            setTextColor(pickerColor.toArgb())
                            setFormatter { v -> String.format("%02d", v) }
                            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                            setOnValueChangedListener { _, _, v -> onChange(v) }
                        }
                    },
                    modifier = Modifier.width(130.dp).fillMaxHeight(),
                )
                wheel(0, 23, h) { h = it }
                Text(":", style = MaterialTheme.typography.displayMedium, color = pickerColor)
                wheel(0, 59, m) { m = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { pickerHaptics.confirm(); onConfirm(h, m) }) { Text(Lang.t("OK", "确定")) }
        },
        dismissButton = {
            TextButton(onClick = { pickerHaptics.tap(); onDismiss() }) { Text(Lang.t("Cancel", "取消")) }
        },
    )
}

// buildForm 组装提交体:一次性任务传 日期+时间 → UTC;循环任务算下一个匹配
// 时刻作为首次触发 + 星期合并的 cron;纯待办不带提醒。
// EN: assemble the submit body: one-off sends date+time as UTC; recurring
// computes the next matching moment as the first fire plus a merged-weekday
// cron; plain todos carry no reminder at all.
private fun buildForm(
    task: TaskDto?,
    content: String,
    hasReminder: Boolean,
    recurring: Boolean,
    cronEditable: Boolean,
    dateEpochDay: Long,
    hour: Int,
    minute: Int,
    weekdays: Set<Int>,
    tz: java.time.ZoneId,
): TaskForm {
    if (!hasReminder) {
        return TaskForm(
            content = content,
            remindAt = null,
            cron = null,
            clearRemind = if (task?.remindNextAt?.isNotBlank() == true || task?.cron?.isNotBlank() == true) true else null,
        )
    }
    if (recurring) {
        // 认不出来的循环规则:只提交正文。服务端的 PATCH 把缺省的 remind_at/cron 视为"不改",
        // 所以原表达式和它的下次触发时间都原样保留。
        // EN: an unrecognised recurrence: submit the content only. The server's PATCH treats an absent
        // remind_at/cron as "unchanged", so the original expression and its next fire time both survive.
        if (!cronEditable) return TaskForm(content = content)
        if (weekdays.isEmpty()) return TaskForm(content = content)
        val cron = String.format("%02d %02d * * %s", minute, hour, CronSchedule.cronDowExpr(weekdays))
        val first = CronSchedule.nextMatching(tz, ZonedDateTime.now(tz), hour, minute, weekdays)
        return TaskForm(
            content = content,
            remindAt = first.toInstant().toString(),
            cron = cron,
        )
    }
    val local = LocalDateTime.of(LocalDate.ofEpochDay(dateEpochDay), LocalTime.of(hour, minute))
        .atZone(tz)
    return TaskForm(
        content = content,
        remindAt = local.toInstant().toString(),
        cron = null,
    )
}

/**
 * 循环周期选择:三个预设 + 七个星期圆钮 + 一句人话回读。
 *
 * 原来这里是**十个开关**,一行一个:每天、工作日、周末、每周一 … 每周日。问题是这十个选项的
 * 日期集合是**互相重叠**的,而开关的语义是"这一项独立地开或关"。于是选了"每天"之后,十个开关
 * 全部显示为打开 —— 因为"工作日"「周末」「每周一」的日期确实都被包含了。技术上没算错,读起来
 * 却像一个坏掉的多选控件:界面同时声称"每天""工作日""周末"三件事都成立,而用户根本无法从中看出
 * 自己实际选了什么,也不知道该关掉哪一个才能改成只在周一。
 *
 * 现在把两种东西分开:
 *  - **预设是动作,不是状态**。「每天」「工作日」「周末」是三个按钮,点下去**设置**选择;它们
 *    不显示选中态,因为它们本来就不是状态 —— 状态在下面那七个钮上。
 *  - **星期是状态**。七个圆钮就是真正被选中的那几天,一个也不重叠,永远只有一种读法。
 *
 * 选中态用**实心 primary + onPrimary 文字**,不用浅色填充。CLAUDE.md 里那条教训在这里同样成立:
 * 卡片本身是浅紫,任何浅紫填充都到不了 3:1,只能算"一个台阶"而不是全部信号。实心主色则是一个
 * 4.5:1 以上的对比,不依赖调色板也不依赖动态取色。
 *
 * 最后回读一句「每天 16:35」——它和待办列表里显示的是同一个函数([CronSchedule.describe]),
 * 所以用户在这里看到的措辞和保存之后在列表里看到的完全一致。
 *
 * EN: the recurrence picker — three presets, seven weekday buttons, and one plain-language readback.
 *
 * This used to be TEN switches, one per row: every day, weekdays, weekends, Monday … Sunday. The
 * problem is that those ten options have OVERLAPPING day sets, while a switch means "this one item is
 * independently on or off". So picking "every day" showed all ten switches on — because the days of
 * "weekdays", "weekends" and "Monday" genuinely are all included. Not miscomputed, but it reads as a
 * broken multi-select: the UI simultaneously claims every day AND weekdays AND weekends, the user
 * cannot see what is actually selected, and has no idea which switch to turn off to mean "Mondays
 * only".
 *
 * The two kinds of thing are now separate. Presets are ACTIONS, not state: the three buttons SET the
 * selection and carry no selected look, because they are not state — the state is the seven buttons
 * below. Weekdays are STATE: seven buttons that are exactly the selected days, non-overlapping, with
 * only one possible reading.
 *
 * Selection is a SOLID primary fill with onPrimary text rather than a light tint. The lesson recorded
 * in CLAUDE.md applies here too: the card is itself light violet, so no light violet fill can reach
 * 3:1 — a tint can only ever be a step, never the whole signal. A solid brand fill is a 4.5:1-plus
 * contrast that depends on neither the palette nor dynamic colour.
 *
 * The readback uses the SAME function the todo list uses (CronSchedule.describe), so the wording seen
 * while editing is exactly the wording seen in the list after saving.
 */
@Composable
private fun WeekdayPicker(
    days: Set<Int>,
    hour: Int,
    minute: Int,
    haptics: Haptics,
    onChange: (Set<Int>) -> Unit,
) {
    Text(
        Lang.t("Repeat on:", "循环周期:"),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    // 预设 = 动作。只保留真正是"快捷方式"的三个;每周一~每周日在下面那排钮里点一下就到,
    // 再给它们各自一个预设按钮纯属重复。
    // EN: presets = actions. Only the three that are genuinely shortcuts are kept; Monday…Sunday are
    // one tap away on the row below, so a preset button each would be pure duplication.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Lang.t("Every day", "每天") to (0..6).toSet(),
            Lang.t("Weekdays", "工作日") to setOf(1, 2, 3, 4, 5),
            Lang.t("Weekends", "周末") to setOf(0, 6),
        ).forEach { (label, preset) ->
            AssistChip(
                onClick = haptics.selecting { onChange(preset) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
    // 星期 = 状态。顺序从周一开始(周日排最后),因为那是中文与大多数地区读一周的方式;cron 的
    // 0=周日 只是存储编号,不该决定显示顺序。
    // EN: weekdays = state. Displayed Monday-first with Sunday last, which is how the week is read in
    // Chinese and in most locales; cron's 0=Sunday is a storage number and must not dictate the
    // display order.
    val order = listOf(1, 2, 3, 4, 5, 6, 0)
    val names = if (Lang.current == "zh") mapOf(
        1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 0 to "日",
    ) else mapOf(
        1 to "Mo", 2 to "Tu", 3 to "We", 4 to "Th", 5 to "Fr", 6 to "Sa", 0 to "Su",
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        order.forEach { d ->
            val on = d in days
            Surface(
                onClick = {
                    haptics.toggle(!on)
                    onChange(if (on) days - d else days + d)
                },
                shape = CircleShape,
                color = if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                contentColor = if (on) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
                border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.weight(1f).aspectRatio(1f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(names[d] ?: "", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    // 回读。选了天才回读 —— 没选天时该说的是那句错误提示,而不是一个半成品的描述。
    // EN: the readback, only once days are chosen — with none picked, the thing to say is the error
    // below, not a half-formed description.
    if (days.isEmpty()) {
        Text(
            Lang.t("Pick at least one day", "请至少选择一天"),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        val cron = String.format("%02d %02d * * %s", minute, hour, CronSchedule.cronDowExpr(days))
        val desc = CronSchedule.describe(cron, Lang.current == "zh")
        if (desc.isNotBlank()) {
            Text(
                Lang.t("Reminds: ", "提醒时间:") + desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

/**
 * 快捷时间一行。
 *
 * 四个偏移覆盖两类不同的意图:「+10 分钟」「+1 小时」是**相对现在**往后挪一点,「今晚」「明早」
 * 是挪到某个日常锚点。相对偏移从现在起算而不是从原提醒时间起算 —— 原提醒可能已经响过,基于一个
 * 过去的时刻加十分钟得到的仍然是过去,存下去会立刻再响一次。
 *
 * 「今晚 20:00」如果已经过了就顺延到明晚,否则这个"快捷时间"会给出一个立刻触发的提醒。
 *
 * EN: the quick-time row. The four offsets cover two intents: "+10 min" / "+1 hour" nudge forward
 * RELATIVE TO NOW, while "tonight" / "tomorrow morning" jump to a daily anchor. The relative offsets
 * count from now rather than from the existing reminder time: that reminder may already have fired,
 * and ten minutes after a past instant is still in the past, which would fire again immediately on
 * save. "Tonight 20:00" rolls to tomorrow once it has passed, or this shortcut would hand back a time
 * that rings the moment it is saved.
 */
@Composable
private fun QuickTimeRow(vm: SecretaryViewModel, onPick: (Long, Int, Int) -> Unit) {
    val haptics = rememberHaptics(vm)
    val zone = Times.tzOrDefault(vm.timezone)
    val now = ZonedDateTime.now(zone)
    val options = listOf(
        Lang.t("+10 min", "+10 分钟") to now.plusMinutes(10),
        Lang.t("+1 hour", "+1 小时") to now.plusHours(1),
        Lang.t("Tonight", "今晚") to
            now.withHour(20).withMinute(0).withSecond(0)
                .let { if (it.isAfter(now)) it else it.plusDays(1) },
        Lang.t("Tomorrow 9am", "明早9点") to
            now.plusDays(1).withHour(9).withMinute(0).withSecond(0),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            Lang.t("Quick times", "快捷时间"),
            style = MaterialTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (label, at) ->
                AssistChip(
                    onClick = haptics.selecting {
                        onPick(at.toLocalDate().toEpochDay(), at.hour, at.minute)
                    },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}
