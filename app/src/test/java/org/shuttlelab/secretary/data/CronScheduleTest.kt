package org.shuttlelab.secretary.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 循环提醒的星期 ↔ cron 换算与"下一次触发时刻"的计算。
 *
 * 这块是客户端最容易算错、又最难在设备上发现的逻辑:算错一天,用户就是在错误的
 * 时间被提醒(或者根本不被提醒),而且要等到那一天才暴露。全部是纯函数,不碰
 * Android framework,所以能跑普通 JVM 单元测试。
 *
 * 约定:cron 星期字段 0=周日,1=周一…6=周六,与服务端 robfig/cron 一致。
 *
 * EN: weekday↔cron conversion and next-fire-time computation for recurring
 * reminders — the client's most error-prone logic and the hardest to catch by
 * hand (an off-by-one day means the user is reminded at the wrong time, and it
 * only surfaces on that day). All pure functions, so plain JVM tests work.
 */
class CronScheduleTest {

    // ---- parseCronDow ----

    @Test
    fun `star means every day`() {
        assertEquals((0..6).toSet(), CronSchedule.parseCronDow("*"))
    }

    @Test
    fun `comma list is parsed`() {
        assertEquals(setOf(1, 3, 5), CronSchedule.parseCronDow("1,3,5"))
    }

    @Test
    fun `range is expanded inclusively`() {
        assertEquals(setOf(1, 2, 3, 4, 5), CronSchedule.parseCronDow("1-5"))
    }

    @Test
    fun `mixed range and list`() {
        assertEquals(setOf(0, 1, 2, 6), CronSchedule.parseCronDow("1-2,6,0"))
    }

    @Test
    fun `whitespace around parts is tolerated`() {
        assertEquals(setOf(1, 6), CronSchedule.parseCronDow(" 1 , 6 "))
    }

    @Test
    fun `out of range day is rejected`() {
        assertNull(CronSchedule.parseCronDow("7"))
        assertNull(CronSchedule.parseCronDow("1-7"))
    }

    @Test
    fun `non numeric is rejected`() {
        assertNull(CronSchedule.parseCronDow("mon"))
        assertNull(CronSchedule.parseCronDow(""))
    }

    @Test
    fun `descending range is rejected rather than silently empty`() {
        assertNull(CronSchedule.parseCronDow("5-1"))
    }

    // ---- cronDowExpr ----

    @Test
    fun `expr is sorted and comma joined`() {
        assertEquals("0,1,6", CronSchedule.cronDowExpr(setOf(6, 0, 1)))
    }

    @Test
    fun `expr round trips through parse`() {
        val days = setOf(0, 2, 4)
        assertEquals(days, CronSchedule.parseCronDow(CronSchedule.cronDowExpr(days)))
    }

    @Test
    fun `weekdays round trip`() {
        val weekdays = setOf(1, 2, 3, 4, 5)
        assertEquals(weekdays, CronSchedule.parseCronDow(CronSchedule.cronDowExpr(weekdays)))
    }

    // ---- nextMatching ----

    private val tz: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 2035-07-09 是周一(dayOfWeek.value=1,cron dow=1)。 */
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): ZonedDateTime =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, tz)

    @Test
    fun `picks later time on the same day`() {
        val now = at(2035, 7, 9, 8, 0) // Monday 08:00
        val next = CronSchedule.nextMatching(tz, now, 9, 30, setOf(1))
        assertEquals(at(2035, 7, 9, 9, 30), next)
    }

    @Test
    fun `rolls to next week when today's time already passed`() {
        val now = at(2035, 7, 9, 10, 0) // Monday 10:00
        val next = CronSchedule.nextMatching(tz, now, 9, 30, setOf(1))
        assertEquals(at(2035, 7, 16, 9, 30), next) // the following Monday
    }

    @Test
    fun `is strictly after now, never equal`() {
        val now = at(2035, 7, 9, 9, 30) // exactly the target time
        val next = CronSchedule.nextMatching(tz, now, 9, 30, setOf(1))
        assertTrue("next must be strictly after now", next.isAfter(now))
        assertEquals(at(2035, 7, 16, 9, 30), next)
    }

    @Test
    fun `skips to the next matching weekday`() {
        val now = at(2035, 7, 9, 12, 0) // Monday
        // Saturday(6) + Sunday(0): 2035-07-14 is Saturday.
        val next = CronSchedule.nextMatching(tz, now, 8, 0, setOf(0, 6))
        assertEquals(at(2035, 7, 14, 8, 0), next)
    }

    @Test
    fun `sunday maps to cron zero not seven`() {
        val now = at(2035, 7, 9, 12, 0) // Monday
        val next = CronSchedule.nextMatching(tz, now, 7, 0, setOf(0))
        assertEquals(java.time.DayOfWeek.SUNDAY, next.dayOfWeek)
        assertEquals(at(2035, 7, 15, 7, 0), next)
    }

    @Test
    fun `every day picks tomorrow when today has passed`() {
        val now = at(2035, 7, 9, 23, 0)
        val next = CronSchedule.nextMatching(tz, now, 7, 0, (0..6).toSet())
        assertEquals(at(2035, 7, 10, 7, 0), next)
    }
}

/**
 * `describe` 的测试。
 *
 * 它存在的理由是待办列表里"循环任务和一次性提醒看起来一模一样" —— 两者都只显示下一次触发时间。
 * 所以这个函数产出的那句话就是用户判断"勾掉它会发生什么"的唯一依据,措辞错了比不显示更糟。
 *
 * EN: tests for `describe`. It exists because a recurring task and a one-off reminder looked
 * IDENTICAL in the todo list — both showed only the next fire time. The sentence this function
 * produces is therefore the user's only basis for judging what ticking the row will do, and getting
 * the wording wrong is worse than showing nothing.
 */
class CronDescribeTest {

    @Test
    fun `every day collapses to a preset rather than listing seven days`() {
        assertEquals("每天 16:35", CronSchedule.describe("35 16 * * *", zh = true))
        assertEquals("Every day 16:35", CronSchedule.describe("35 16 * * *", zh = false))
        // 显式列出全部七天与 `*` 必须读成同一件事 —— agent 写哪种都可能。
        // EN: all seven days listed explicitly must read the same as `*`; the agent may write either.
        assertEquals("每天 09:00", CronSchedule.describe("00 09 * * 0,1,2,3,4,5,6", zh = true))
    }

    @Test
    fun `weekday and weekend sets use their names`() {
        assertEquals("工作日 09:00", CronSchedule.describe("00 09 * * 1,2,3,4,5", zh = true))
        assertEquals("Weekends 10:30", CronSchedule.describe("30 10 * * 0,6", zh = false))
        // 范围写法与逗号写法等价。
        // EN: a range is equivalent to the comma form.
        assertEquals("工作日 09:00", CronSchedule.describe("00 09 * * 1-5", zh = true))
    }

    @Test
    fun `an arbitrary day set is listed, Sunday numbered 0`() {
        // 0=周日 是服务端 robfig-cron 的编号。这一条钉住它:如果哪天把 0 读成周一,每条循环提醒
        // 都会在界面上显示成差一天,而实际触发时间是对的 —— 一个只在文字上出现的错误最难发现。
        // EN: 0=Sunday is the server's robfig/cron numbering. This pins it: read 0 as Monday and every
        // recurring reminder would DISPLAY a day off while firing correctly — an error that shows up
        // only in words is the hardest kind to notice.
        assertEquals("每周一、三 20:00", CronSchedule.describe("00 20 * * 1,3", zh = true))
        assertEquals("Sun, Mon 20:00", CronSchedule.describe("00 20 * * 0,1", zh = false))
    }

    @Test
    fun `a single day uses its own preset name`() {
        assertEquals("每周一 08:00", CronSchedule.describe("00 08 * * 1", zh = true))
        assertEquals("Sunday 08:00", CronSchedule.describe("00 08 * * 0", zh = false))
    }

    @Test
    fun `shapes this app never generates return empty rather than a guess`() {
        // 返回空串让调用方退回到只显示下次时间。猜一句错的描述比不描述糟得多:用户会照着那句话
        // 安排事情。
        // EN: returning "" makes the caller fall back to the next time alone. Guessing a wrong
        // description is far worse than none — the user plans around that sentence.
        assertEquals("", CronSchedule.describe("00 08 1 * *", zh = true))   // day-of-month
        assertEquals("", CronSchedule.describe("00 08 * 6 *", zh = true))   // month
        assertEquals("", CronSchedule.describe("*/15 * * * *", zh = true))  // step minutes
        assertEquals("", CronSchedule.describe("not a cron", zh = true))
        assertEquals("", CronSchedule.describe("", zh = true))
    }
}

/**
 * `isWeekdaySchedule` 的测试 —— 它守的是一个"打开+保存"就会发生的静默数据丢失。
 *
 * 编辑器只读 cron 的星期字段、回写时把日与月固定写成 `* *`。所以一条「每月1号9点」被打开时,
 * 星期字段的 `*` 会被读成"每天"、七天全亮,按一下保存就变成「每天9点」—— 用户什么都没改。
 * 这个函数是编辑器判断"这条规则不是我能表达的、必须原样保留"的唯一依据,所以它宁可**误判为不可编辑**,
 * 也不能把一条它其实表达不了的规则判成可编辑。
 *
 * EN: tests for isWeekdaySchedule, which guards a silent data loss reachable by open-then-save. The
 * editor reads only the weekday field and pins day-of-month and month to `* *` on write-back, so a
 * "09:00 on the 1st of each month" rule has its `*` weekday read as "every day", all seven days light
 * up, and one tap on Save turns it into "every day at 09:00" — with the user having changed nothing.
 * This function is the editor's only basis for "this rule is not mine to express, preserve it", so it
 * must err towards NOT editable rather than call a rule editable that it cannot in fact represent.
 */
class CronEditableTest {

    @Test
    fun `weekday plus time shapes are editable`() {
        assertTrue(CronSchedule.isWeekdaySchedule("35 16 * * *"))
        assertTrue(CronSchedule.isWeekdaySchedule("00 09 * * 1,2,3,4,5"))
        assertTrue(CronSchedule.isWeekdaySchedule("00 09 * * 1-5"))
        assertTrue(CronSchedule.isWeekdaySchedule("30 20 * * 0"))
    }

    @Test
    fun `day-of-month and month schedules are NOT editable`() {
        // 这两条是核心:它们的星期字段都是 `*`,所以旧代码会把它们读成"每天"并在保存时毁掉。
        // EN: these two are the crux — both have `*` in the weekday field, so the old code read them as
        // "every day" and destroyed them on save.
        assertFalse(CronSchedule.isWeekdaySchedule("00 09 1 * *"))   // 1st of each month
        assertFalse(CronSchedule.isWeekdaySchedule("00 09 * 6 *"))   // every day in June
        assertFalse(CronSchedule.isWeekdaySchedule("00 09 15 6 *"))  // June 15th
    }

    @Test
    fun `step and range expressions in minute or hour are NOT editable`() {
        // 分钟/小时不是单一整数时,界面上那个"时间"根本无法表示它。
        // EN: when minute/hour is not a single integer, the UI's "time" cannot represent it at all.
        assertFalse(CronSchedule.isWeekdaySchedule("*/15 * * * *"))
        assertFalse(CronSchedule.isWeekdaySchedule("0 9-17 * * 1-5"))
        assertFalse(CronSchedule.isWeekdaySchedule("0,30 9 * * *"))
    }

    @Test
    fun `malformed or empty expressions are NOT editable`() {
        assertFalse(CronSchedule.isWeekdaySchedule(""))
        assertFalse(CronSchedule.isWeekdaySchedule("35 16 * *"))     // too few fields
        assertFalse(CronSchedule.isWeekdaySchedule("not a cron"))
        assertFalse(CronSchedule.isWeekdaySchedule("35 16 * * 9"))   // weekday out of range
    }
}
