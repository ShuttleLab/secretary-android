package org.shuttlelab.secretary.data

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 循环提醒的排期规则:cron 星期字段的解析与生成,以及"下一次该在什么时候响"。
 *
 * 这些函数原来住在 `ui/TaskEditScreen.kt` 里。它们不碰 Compose、不碰 Android,是纯逻辑,
 * 而**项目里唯一覆盖它们的单测**(`CronScheduleTest`)因此只能去 import 一个 UI 文件 ——
 * 测试文件本身也就被摆在了 `test/.../ui/` 下面。搬到 data 层之后,"可测的纯逻辑"和"要靠
 * 真机验证的界面"这条线才和目录结构对上。
 *
 * 星期编号必须与服务端的 robfig/cron 一致:**0=周日**,1=周一 … 6=周六。这个约定不是随便
 * 选的 —— 客户端生成的 cron 表达式要交给服务端调度器执行,两边对"1"是周一还是周二的理解
 * 一旦分叉,每条循环提醒都会差一天,而且**在客户端上看起来完全正常**。
 *
 * EN: scheduling rules for recurring reminders — parsing and generating the cron weekday
 * field, and working out when the next occurrence falls.
 *
 * These functions used to live in `ui/TaskEditScreen.kt`. They touch neither Compose nor
 * Android and are pure logic, yet the only unit tests in the project that cover them
 * (`CronScheduleTest`) therefore had to import a UI file — and the test itself sat under
 * `test/.../ui/` as a result. Moving them to the data layer makes the directory structure
 * match the real line: pure logic that can be tested, versus UI that has to be checked on a
 * device.
 *
 * The weekday numbering must match the server's robfig/cron: **0=Sunday**, 1=Monday …
 * 6=Saturday. That convention is not arbitrary — the client generates cron expressions for
 * the server's scheduler to run, and if the two sides ever disagree about whether "1" means
 * Monday or Tuesday, every recurring reminder fires a day off while looking perfectly correct
 * on the client.
 */
object CronSchedule {

    /** 周期选项:key = cron dow 集合(1..6 周一~周六,0 周日)。 */
    data class RecurOption(val labelEn: String, val labelZh: String, val days: Set<Int>)

    val recurOptions = listOf(
        RecurOption("Every day", "每天", (0..6).toSet()),
        RecurOption("Weekdays", "工作日", setOf(1, 2, 3, 4, 5)),
        RecurOption("Weekends", "周末", setOf(0, 6)),
        RecurOption("Monday", "每周一", setOf(1)),
        RecurOption("Tuesday", "每周二", setOf(2)),
        RecurOption("Wednesday", "每周三", setOf(3)),
        RecurOption("Thursday", "每周四", setOf(4)),
        RecurOption("Friday", "每周五", setOf(5)),
        RecurOption("Saturday", "每周六", setOf(6)),
        RecurOption("Sunday", "每周日", setOf(0)),
    )

    /** 把 cron 的星期字段解析成集合(支持 *、a-b、a,b)。失败返回 null。 */
    fun parseCronDow(field: String): Set<Int>? {
        val out = mutableSetOf<Int>()
        for (part in field.split(",")) {
            val p = part.trim()
            when {
                p == "*" -> return (0..6).toSet()
                p.contains("-") -> {
                    val r = p.split("-")
                    if (r.size != 2) return null
                    val a = r[0].toIntOrNull() ?: return null
                    val b = r[1].toIntOrNull() ?: return null
                    if (a !in 0..6 || b !in 0..6 || a > b) return null
                    for (d in a..b) out += d
                }
                else -> {
                    val d = p.toIntOrNull() ?: return null
                    if (d !in 0..6) return null
                    out += d
                }
            }
        }
        return out
    }

    /**
     * 这条 cron 是否是"每周几 + 固定时刻"这一种形状 —— 也就是编辑器唯一能表达的那一种。
     *
     * 编辑器只读 cron 的**星期**字段,回写时把"日"和"月"两个字段固定写成 `* *`。所以像
     * `0 9 1 * *`(每月 1 号 9 点)这样的表达式,它会把星期字段的 `*` 读成"每天",界面显示七天全选,
     * 而按一下「保存」就把它改写成 `00 09 * * 0,1,2,3,4,5,6` —— **每月一次变成了每天一次**,而且
     * 用户什么都没改、只是打开看了一眼。这是静默的数据丢失,只需要"打开 + 保存"就会发生。
     *
     * agent 完全有可能写出这种表达式(服务端只校验 cron 能否解析,不限制形状),所以编辑器必须能
     * 认出"这不是我能编辑的东西",然后**原样保留**它。
     *
     * EN: is this cron the "weekday + fixed time" shape — the only one the editor can express?
     * The editor reads only the WEEKDAY field and pins day-of-month and month to `* *` when writing
     * back. So an expression like `0 9 1 * *` (09:00 on the 1st of each month) has its `*` weekday
     * field read as "every day", the UI lights all seven days, and one tap on Save rewrites it as
     * `00 09 * * 0,1,2,3,4,5,6` — MONTHLY becomes DAILY, with the user having changed nothing and
     * merely opened the task. That is silent data loss reachable by open-then-save alone.
     * The agent can readily produce such an expression (the server only validates that a cron parses,
     * not its shape), so the editor has to recognise "this is not mine to edit" and preserve it as-is.
     */
    fun isWeekdaySchedule(cron: String): Boolean {
        val f = cron.trim().split(Regex("\\s+"))
        if (f.size < 5) return false
        if (f[0].toIntOrNull() == null || f[1].toIntOrNull() == null) return false
        if (f[2] != "*" || f[3] != "*") return false
        return parseCronDow(f[4])?.isNotEmpty() == true
    }

    /**
     * 把一条 cron 表达式说成人话:「每天 16:35」「工作日 09:00」「周一、周三 20:00」。
     *
     * 待办列表需要这句话,因为**下一次触发时间和循环规则是两件不同的事**。列表里显示的是
     * 「8月5日 16:35」,而它和一条一次性提醒的显示完全一样 —— 用户看不出这是一条每天都会响的
     * 任务,于是"勾掉它"这个动作的后果也就无从判断。
     *
     * 解析不了就返回空串,由调用方退回到只显示时间:一条描述不出来的规则不该让整行显示不出来。
     *
     * EN: put a cron expression into words — "Every day 16:35", "Weekdays 09:00", "Mon, Wed 20:00".
     * The todo list needs this because the NEXT FIRE TIME and the RECURRENCE RULE are two different
     * facts: the list shows "Aug 5 16:35", which looks exactly like a one-off reminder, so the user
     * cannot see that this is a task that rings every day — and therefore cannot judge what ticking
     * it off will do. Returns "" if the expression cannot be read, and the caller falls back to the
     * time alone: a rule we cannot describe must not stop the row from rendering.
     */
    fun describe(cron: String, zh: Boolean): String {
        val f = cron.trim().split(Regex("\\s+"))
        if (f.size < 5) return ""
        val minute = f[0].toIntOrNull() ?: return ""
        val hour = f[1].toIntOrNull() ?: return ""
        // 只描述"每周几 + 固定时刻"这一种形状 —— 那正是本 App 能生成的全部。agent 理论上可以写出
        // 别的(例如 dom/month),那种情况下不猜,交给调用方只显示时间。
        // EN: only the "weekday + fixed time" shape is described, which is all this app can generate.
        // The agent could in principle write something else (dom/month), and rather than guess, the
        // caller falls back to the time alone.
        if (f[2] != "*" || f[3] != "*") return ""
        val days = parseCronDow(f[4]) ?: return ""
        val time = String.format("%02d:%02d", hour, minute)
        recurOptions.firstOrNull { it.days == days }?.let {
            return (if (zh) it.labelZh else it.labelEn) + " " + time
        }
        if (days.isEmpty()) return ""
        val names = if (zh) listOf("日", "一", "二", "三", "四", "五", "六")
        else listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val listed = days.sorted().joinToString(if (zh) "、" else ", ") { names[it] }
        return (if (zh) "每周$listed $time" else "$listed $time")
    }

    /** 星期集合 → cron dow 表达式(如 1,2,3,4,5,6)。 */
    fun cronDowExpr(days: Set<Int>): String = days.sorted().joinToString(",")

    /**
     * 下一个匹配 (weekday∈days 且 time) 的时刻(用户时区),严格晚于 now。
     * EN: next moment matching (weekday in days AND time) in the user's tz, strictly
     * after now.
     */
    fun nextMatching(
        loc: ZoneId,
        now: ZonedDateTime,
        hour: Int,
        minute: Int,
        days: Set<Int>,
    ): ZonedDateTime {
        var d = now.toLocalDate()
        while (true) {
            val t = LocalDateTime.of(d, LocalTime.of(hour, minute)).atZone(loc)
            if (t.isAfter(now) && (d.dayOfWeek.value % 7) in days) return t
            d = d.plusDays(1)
        }
    }
}
