package org.shuttlelab.secretary.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.shuttlelab.secretary.push.NotifDedup

/**
 * 服务端时间(UTC RFC3339)→ 本地闹钟触发时刻的换算,以及去重键的格式。
 * 换算错了闹钟就挂在错误的时刻;去重键与服务端对不上,提醒就会响两次。
 * EN: server time (UTC RFC3339) → local alarm trigger instant, plus the dedup
 * key format. Get the former wrong and alarms fire at the wrong moment; get the
 * latter out of sync with the server and every reminder alerts twice.
 */
class TimesTest {

    @Test
    fun `parses rfc3339 utc to epoch millis`() {
        // 2035-01-01T00:00:00Z
        assertEquals(2051222400000L, Times.epochMillis("2035-01-01T00:00:00Z"))
    }

    @Test
    fun `blank yields null rather than zero`() {
        // 返回 0 会被当成 1970,闹钟立刻触发 —— 必须是 null。
        assertNull(Times.epochMillis(""))
    }

    @Test
    fun `unparseable yields null`() {
        assertNull(Times.epochMillis("not-a-time"))
        assertNull(Times.epochMillis("2035-01-01 00:00:00")) // 缺 T/Z,非 RFC3339
    }

    // 不带年份时,明年的"8月3日 14:16"与今年的完全无法区分 —— 用户设了一个明年的提醒,
    // 列表里看起来就像今年的。而无条件加年份又是噪音(绝大多数提醒都在几天内),所以只在
    // 跨年时带上。这两个测试把这条规则的两侧都钉住。
    // EN: without the year, next August's "Aug 3, 14:16" reads exactly like this
    // August's — a reminder set for next year looks like one set for this year. Adding
    // it unconditionally is noise since almost every reminder is days away, so it
    // appears only across a year boundary. These two pin both sides of that rule.
    @Test
    fun `a date in another year carries the year`() {
        val out = Times.format("2035-08-03T06:16:00Z", "Asia/Shanghai")
        if (!out.contains("2035")) {
            throw AssertionError("a 2035 reminder must show its year, got \"$out\"")
        }
    }

    @Test
    fun `a date in the current year omits the year`() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val year = java.time.ZonedDateTime.now(zone).year
        // 当年 6 月 15 日中午 —— 与"现在"同年,但不会撞上年初/年末的边界。
        val utc = java.time.ZonedDateTime.of(year, 6, 15, 12, 0, 0, 0, zone)
            .toInstant().toString()
        val out = Times.format(utc, "Asia/Shanghai")
        if (out.contains(year.toString())) {
            throw AssertionError("a same-year reminder should not repeat the year, got \"$out\"")
        }
    }

    @Test
    fun `tzOrDefault falls back instead of throwing`() {
        assertEquals("Asia/Shanghai", Times.tzOrDefault("Nowhere/Nothing").id)
        assertEquals("Europe/London", Times.tzOrDefault("Europe/London").id)
    }

    @Test
    fun `dedup key matches the server's task-at-firetime shape`() {
        // 必须与服务端 im.Reminder.MsgID 完全一致,否则本地闹钟与推送互相认不出。
        assertEquals("42@2035-01-01T00:00:00Z", NotifDedup.msgId(42, "2035-01-01T00:00:00Z"))
    }

    // 分组标签的日期必须按**账号时区**算,不是设备时区、不是 UTC。刚过 UTC 午夜的那个时刻
    // 是这条规则唯一会暴露的地方:00:30Z 在上海已是当天早上 8:30,而在洛杉矶还是前一天下午。
    //
    // 用一个固定的过去时刻,而不是"现在附近":对当前时刻来说,参照的"今天"也随时区一起偏移,
    // 两边都会正确地答"今天",偏移互相抵消 —— 那是对的行为,但也就测不出日界。
    //
    // EN: the date in a group label must be computed in the ACCOUNT's zone, not the device's
    // and not UTC. Just past UTC midnight is the only place this rule shows itself: 00:30Z is
    // already 08:30 that morning in Shanghai but still the previous afternoon in Los Angeles.
    // A fixed instant in the past is used rather than one near "now": for a current instant the
    // reference "today" shifts with the zone as well, so both sides correctly answer "Today"
    // and the offsets cancel — right behaviour, but it cannot exercise the boundary.
    @Test
    fun `day label resolves the date in the account timezone`() {
        val utc = "2020-08-04T00:30:00Z"
        val shanghai = Times.dayLabel(utc, "Asia/Shanghai")
        val la = Times.dayLabel(utc, "America/Los_Angeles")
        if (shanghai == la) {
            throw AssertionError(
                "the same instant must land on different dates in these zones, got \"$shanghai\" for both",
            )
        }
        if (!shanghai.contains("4") || !la.contains("3")) {
            throw AssertionError("want Aug 4 in Shanghai and Aug 3 in LA, got \"$shanghai\" / \"$la\"")
        }
    }

    @Test
    fun `day label says today for now and yesterday for a day earlier`() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val now = java.time.ZonedDateTime.now(zone)
        // 用当天中午而不是"此刻":此刻若正好在午夜附近,减一天可能仍落在同一天。
        // EN: midday rather than "right now" — near midnight, minus one day can still land
        // on the same date.
        val today = now.withHour(12).withMinute(0).toInstant().toString()
        val yesterday = now.withHour(12).withMinute(0).minusDays(1).toInstant().toString()
        assertEquals(Lang.t("Today", "今天"), Times.dayLabel(today, "Asia/Shanghai"))
        assertEquals(Lang.t("Yesterday", "昨天"), Times.dayLabel(yesterday, "Asia/Shanghai"))
    }

    @Test
    fun `time of day is the account zone wall clock`() {
        // 06:16Z + 8h = 14:16 上海时间。
        assertEquals("14:16", Times.timeOfDay("2026-08-03T06:16:00Z", "Asia/Shanghai"))
        assertEquals("", Times.timeOfDay("", "Asia/Shanghai"))
    }
}
