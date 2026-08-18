package org.shuttlelab.secretary.data

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 本地持久化:只有配置项(baseUrl / apiKey / 设备名 / 时区缓存),任务与聊天都
 * 实时从服务端拉取(服务端是唯一数据源,客户端不落库)。
 *
 * EN: local persistence holds config only (baseUrl / apiKey / device name /
 * timezone cache); tasks and chat are always fetched live from the server
 * (the server is the single source of truth).
 */
object Prefs {
    private const val NAME = "secretary"

    // 内置默认服务器,**不可修改** —— 没有任何界面暴露它。这条注释以前写着"设置页底部
    // 「高级」区可改",那个区域从来没有存在过。
    // EN: the baked-in server URL, NOT user-editable — no UI exposes it. This comment used to
    // claim it was editable under "Settings → Advanced", a section that never existed.
    const val DEFAULT_BASE_URL = "https://secretary-api.shuttlelab.org"

    const val KEY_API_KEY = "api_key"        // 登录后服务端签发的设备 key
    const val KEY_USERNAME = "username"      // 登录账号,设置页显示用
    const val KEY_DEVICE_NAME = "device_name"
    const val KEY_TZ = "tz"          // 缓存 /me 的时区,秒开首页不用等网络
    const val KEY_USER_ID = "user_id"
    const val KEY_THEME = "theme"                     // "system" | "light" | "dark"
    const val KEY_DYNAMIC_COLOR = "dynamic_color"     // "1" = Material You 动态取色

    // 触感反馈。**默认开启**,而"未设置"即视为开启 —— 所以键不存在时也是开。
    // 之所以敢默认开:它的成本已经被系统那层兜住了(关掉系统的「触感反馈」总开关,我们的调用就什么
    // 也不做),而且震动只出现在状态确实改变的地方,不在导航上。见 ui/Haptics.kt。
    // EN: haptic feedback, ON by default, with "unset" meaning on — so an absent key is still on.
    // Defaulting on is defensible because the cost is already bounded by the layer below (turning off
    // the system touch-feedback switch silences our calls entirely), and haptics only fire where state
    // actually changed, never on navigation. See ui/Haptics.kt.
    const val KEY_HAPTICS = "haptics"

    /**
     * 强制提示音开关。三态,**默认(未设置)= AUTO**:
     *
     *   ""(未设置) AUTO — 仅当渠道的声音被 ROM 清空时,由 App 自己播铃+震动
     *   "1"        ON   — 用户显式开启:任何情况下都补,包括他自己把渠道设成静默
     *   "0"        OFF  — 用户显式关闭:永不补
     *
     * 为什么默认是 AUTO 而不是 OFF:新用户装完就该能听到提醒,而不需要先去翻设置。
     * AUTO 只在"渠道 importance 正常、但 sound 被清空"这种 AOSP 造不出来、只有 ROM
     * 应用级铃声开关才能造成的状态下生效,所以正常设备上它什么也不做,不会多响一声。
     *
     * 为什么不是无条件默认 ON:用户如果**刻意**把提醒渠道调成了「静默」,越过他去响
     * 是错的。importance 被降到 DEFAULT 以下几乎只可能是用户手动操作,那种情况 AUTO
     * 会闭嘴;只有他显式把这个开关拨到 ON,才表示"我就是要响"。
     *
     * EN: three-state force-sound. Unset = AUTO: play the fallback only when the
     * channel's sound was cleared by the ROM. "1" = the user explicitly wants
     * sound always, even on a channel they silenced themselves. "0" = never.
     * AUTO rather than OFF by default so a fresh install is audible without
     * digging through settings; AUTO only triggers on the healthy-importance +
     * null-sound state that AOSP cannot produce from our config, so it is inert on
     * normal devices. AUTO rather than an unconditional ON because overriding a
     * channel the user deliberately silenced would be wrong — a downgraded
     * importance is almost always a deliberate act, so AUTO stays quiet there and
     * only an explicit ON overrides it.
     */
    const val KEY_FORCE_SOUND = "force_sound"

    enum class ForceSound { AUTO, ON, OFF }

    fun forceSoundMode(ctx: Context): ForceSound = when (get(ctx, KEY_FORCE_SOUND)) {
        "1" -> ForceSound.ON
        "0" -> ForceSound.OFF
        else -> ForceSound.AUTO
    }

    /** 设置页的开关:关掉写 "0"(显式),打开写 "1"(显式)。 */
    fun setForceSound(ctx: Context, on: Boolean) = put(ctx, KEY_FORCE_SOUND, if (on) "1" else "0")

    // 本地闹钟排程的快照(JSON)。开机后 BootReceiver 没有网络也要能重新挂上闹钟,
    // 所以排程必须落地,不能只活在内存里。
    // EN: snapshot of the locally scheduled alarms (JSON). BootReceiver must be
    // able to re-arm them after a reboot without network, so the schedule has to
    // be persisted rather than living only in memory.
    const val KEY_ALARM_SCHEDULE = "alarm_schedule"

    // 未完成任务的离线只读快照,以及它的同步时刻。见 TaskCache 里关于"为何破例落库"的说明。
    // EN: the offline read-only snapshot of open tasks and when it was taken. See TaskCache for
    // why this exception to "no local database" exists.
    const val KEY_TASK_CACHE = "task_cache"
    const val KEY_TASK_CACHE_AT = "task_cache_at"
    const val KEY_CHAT_CACHE = "chat_cache"
    const val KEY_CHAT_CACHE_AT = "chat_cache_at"

    // 最近已提醒过的消息 id(去重用),逗号分隔、有界。
    // EN: recently alerted message ids for dedup — comma separated, bounded.
    const val KEY_SEEN_MSG_IDS = "seen_msg_ids"

    // 最近一次 FCM token 上报的结果,设置页诊断用。推送收不到时,第一件要分清的
    // 事就是"token 有没有登记上",否则只能在服务端和客户端之间来回猜。
    // EN: outcome of the last FCM token registration, shown in Settings. When a
    // push doesn't arrive, the first thing to establish is whether the token was
    // ever registered — otherwise you are guessing between client and server.
    const val KEY_PUSH_STATUS = "push_status"

    // 首启权限引导是否已完成/跳过。国产 ROM 上那三个开关是提醒能否到达的前提,
    // 但读不到状态,只能记录"引导是否走过"。
    // EN: whether the first-run permission walkthrough was completed or skipped.
    // Those ROM switches can't be read back, so all we can record is that the
    // walkthrough was shown.
    const val KEY_SETUP_DONE = "setup_done"

    /**
     * 最近一次 FCM 消息**到达客户端**的时间,以及最近一次本地闹钟**实际触发**的时间。
     *
     * 存在的理由:排查"提醒没响"时,一直分不清三种情况 —— 服务端没发 / 发了但没到设备 /
     * 到了但没弹出。服务端日志只能证明前两者的边界,客户端这边则完全是黑箱,只能靠推测
     * (而推测已经错过好几轮了)。有了这两条时间戳,"FCM 有没有到""闹钟有没有响"就变成
     * 读数而不是猜测。
     *
     * EN: when an FCM message last REACHED the client, and when a local alarm last
     * actually FIRED. Chasing "the reminder didn't go off" kept conflating three
     * cases — never sent / sent but never reached the device / reached it but not
     * shown. The server log only settles the first boundary; the client side was a
     * black box that had to be guessed at, and the guesses have been wrong more
     * than once. These two stamps turn "did FCM arrive?" and "did the alarm fire?"
     * into readouts.
     */
    const val KEY_LAST_PUSH_RECV = "last_push_recv"
    const val KEY_LAST_ALARM_FIRED = "last_alarm_fired"

    /** 记一条带时间戳的事件(诊断用)。 */
    fun stampEvent(ctx: Context, key: String, detail: String = "") {
        val t = java.time.LocalTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
        put(ctx, key, if (detail.isBlank()) t else "$t $detail")
    }

    private fun sp(ctx: Context) =
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String, def: String = ""): String {
        // API key 一律走加密读取,调用方无需关心存储形态。
        if (key == KEY_API_KEY) return getSecret(ctx, def)
        return sp(ctx).getString(key, def) ?: def
    }

    fun put(ctx: Context, key: String, value: String) {
        val stored = if (key == KEY_API_KEY) SecureStore.encrypt(value) else value
        sp(ctx).edit().putString(key, stored).apply()
    }

    /**
     * 读设备 API key。历史版本以明文存储,这里读到明文就地重写成密文,
     * 用户无感升级 —— 不做迁移的话老用户永远享受不到加密。
     * EN: read the device API key. Older versions stored it in plaintext; when
     * we see one, re-encrypt it in place so existing installs are upgraded
     * silently instead of staying plaintext forever.
     */
    private fun getSecret(ctx: Context, def: String): String {
        val raw = sp(ctx).getString(KEY_API_KEY, "") ?: ""
        if (raw.isEmpty()) return def
        if (!SecureStore.isEncrypted(raw)) {
            sp(ctx).edit().putString(KEY_API_KEY, SecureStore.encrypt(raw)).apply()
            return raw
        }
        return SecureStore.decrypt(raw).ifEmpty { def }
    }

    fun remove(ctx: Context, key: String) {
        sp(ctx).edit().remove(key).apply()
    }

    /**
     * 是否已配置完成 = 有登录凭据。
     *
     * 以前还要求 KEY_BASE_URL 非空,但地址是编译期常量([DEFAULT_BASE_URL]),那个键只是
     * 登录时顺手写下的一份副本。于是它给出了一个假的失败模式:副本因为任何原因缺失,
     * 本方法就返回 false,推送注册与对账任务全部静默停摆 —— 而凭据其实完好。
     * 四个后台入口里还有两个读它时忘了加默认值兜底。键已删除,一律直接用常量。
     *
     * EN: configured == holding a credential. This also required KEY_BASE_URL to be
     * non-blank, but the URL is a compile-time constant ([DEFAULT_BASE_URL]) and that key
     * was only a copy written at login. It therefore created a phantom failure mode: lose
     * the copy for any reason and this returns false, silently stopping push registration
     * and the reconcile worker — with a perfectly good credential in hand. Two of the four
     * background readers also forgot the fallback the other two had. The key is gone; the
     * constant is used directly everywhere.
     */
    fun isConfigured(ctx: Context): Boolean = get(ctx, KEY_API_KEY).isNotBlank()

    /** 从 API key 剥离 sec_ 前缀只留尾号,方便在界面上辨别设备。 */
    fun shortKey(apiKey: String): String =
        apiKey.removePrefix("sec_").take(8)

    /** 设备默认名:机型(首次打开写入,后续可在设置里改)。 */
    fun defaultDeviceName(): String =
        android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
}

/**
 * 时间工具:服务端只给 UTC RFC3339,展示时一律按用户时区换算。
 * EN: the server only sends UTC RFC3339; display always converts to the
 * user's timezone (cached from /me).
 */
object Times {
    // 日期格式跟随界面语言:英文界面下渲染成 "8月3日 14:00" 是明显的漏网之鱼。
    // Lang.current 是 Compose 状态,所以切换语言时用到 format 的界面会自动重组。
    // EN: the date format follows the UI language — an English UI rendering
    // "8月3日 14:00" was the one spot i18n missed. Lang.current is Compose state,
    // so screens using format() recompose when the language changes.
    private val zhFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private val enFormatter = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)

    /**
     * 跨年时才带年份的格式。
     *
     * 不带年份的话,明年的「8月3日 14:16」与今年的**完全无法区分** —— 设一个明年的提醒,
     * 列表里看起来就像今年的。但也不该无条件加上年份:绝大多数提醒都在几天内,天天挂着
     * 一个"2026年"纯属噪音。所以按"是否与当前同一年"切换,与邮件客户端、日历的惯例一致。
     *
     * EN: year-bearing formats, used only across a year boundary. Without the year a
     * reminder set for next August is indistinguishable from one this August. But
     * adding it unconditionally is noise, since almost every reminder is days away —
     * so it switches on whether the date falls in the current year, the same
     * convention mail clients and calendars use.
     */
    private val zhFormatterYear = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.CHINA)
    private val enFormatterYear = DateTimeFormatter.ofPattern("MMM d yyyy, HH:mm", Locale.ENGLISH)

    private fun formatter(withYear: Boolean): DateTimeFormatter = when {
        Lang.current == "zh" && withYear -> zhFormatterYear
        Lang.current == "zh" -> zhFormatter
        withYear -> enFormatterYear
        else -> enFormatter
    }

    fun tzOrDefault(tz: String): ZoneId =
        runCatching { ZoneId.of(tz) }.getOrElse { ZoneId.of("Asia/Shanghai") }

    /**
     * 格式化服务端时间(UTC RFC3339)→ 用户时区本地时间字符串;空串返回空。
     * 不在当前年份的日期会带上年份,否则明年的提醒与今年的无法区分。
     * EN: format a server timestamp into the user's timezone. Dates outside the
     * current year carry the year, or a reminder set for next year would be
     * indistinguishable from one this year.
     */
    fun format(utc: String, tz: String): String {
        if (utc.isBlank()) return ""
        return runCatching {
            val zone = tzOrDefault(tz)
            val at = ZonedDateTime.ofInstant(Instant.parse(utc), zone)
            // 按用户时区比较年份 —— 用 UTC 或设备默认时区比,跨年前后会得出不同答案。
            // EN: compare years in the USER's zone; comparing in UTC or the device
            // default would disagree around New Year.
            at.format(formatter(withYear = at.year != ZonedDateTime.now(zone).year))
        }.getOrElse { utc.take(16) }
    }

    /** 服务端 UTC RFC3339 → epoch 毫秒;解析失败返回 null(本地闹钟排程用)。 */
    fun epochMillis(utc: String): Long? =
        if (utc.isBlank()) null else runCatching { Instant.parse(utc).toEpochMilli() }.getOrNull()

    /** "2026-08-03T12:00:00Z" → 用户时区的 ZonedDateTime;失败返回 null。 */
    fun toLocal(utc: String, tz: String): ZonedDateTime? =
        runCatching { ZonedDateTime.ofInstant(Instant.parse(utc), tzOrDefault(tz)) }.getOrNull()

    /**
     * 分组用的日期标签:今天 / 昨天 / 具体日期(跨年时带年份)。
     *
     * 「今天」「昨天」比日期本身好读 —— 归档列表里最常看的就是这两天,而人要把「8月3日」
     * 对上「就是昨天」需要多想一步。再往前就没有这种直觉了,直接给日期。
     *
     * 日界必须按**用户时区**算:用设备时区或 UTC 判断,凌晨那几个小时会把"今天"说成"昨天"。
     *
     * EN: a date label for grouping — Today / Yesterday / an explicit date (carrying the year
     * across a year boundary). "Today" and "Yesterday" read better than the date itself: those
     * two days are what an archive is looked at for most, and turning "Aug 3" into "that was
     * yesterday" costs the reader a step. Further back there is no such intuition, so the date
     * is given directly. The day boundary must be computed in the USER's zone: judging it by
     * the device zone or UTC calls today "yesterday" for the small hours.
     */
    fun dayLabel(utc: String, tz: String): String {
        if (utc.isBlank()) return Lang.t("Unknown date", "日期未知")
        return runCatching {
            val zone = tzOrDefault(tz)
            val at = ZonedDateTime.ofInstant(Instant.parse(utc), zone)
            val today = ZonedDateTime.now(zone).toLocalDate()
            when (at.toLocalDate()) {
                today -> Lang.t("Today", "今天")
                today.minusDays(1) -> Lang.t("Yesterday", "昨天")
                else -> at.format(dayFormatter(withYear = at.year != today.year))
            }
        }.getOrElse { utc.take(10) }
    }

    private val zhDay = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)
    private val enDay = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.ENGLISH)
    private val zhDayYear = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
    private val enDayYear = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    private fun dayFormatter(withYear: Boolean): DateTimeFormatter = when {
        Lang.current == "zh" && withYear -> zhDayYear
        Lang.current == "zh" -> zhDay
        withYear -> enDayYear
        else -> enDay
    }

    /** 只要时刻(HH:mm);日期已经由分组标题给出时用。 */
    fun timeOfDay(utc: String, tz: String): String {
        if (utc.isBlank()) return ""
        return runCatching {
            ZonedDateTime.ofInstant(Instant.parse(utc), tzOrDefault(tz))
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrElse { "" }
    }
}
