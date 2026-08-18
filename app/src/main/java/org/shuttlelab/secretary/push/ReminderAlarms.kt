package org.shuttlelab.secretary.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.data.TaskDto
import org.shuttlelab.secretary.data.Times

/**
 * 本地闹钟排程 —— 提醒送达的**主通道**,推送只是补充。
 *
 * 为什么不能只靠推送:提醒必须在**离线、飞行模式、FCM 故障、无 GMS 机型**上照样
 * 准点响,而 FCM 这四种情况一个都扛不住;即便一切正常,Doze 深度休眠也会把普通
 * 优先级消息压后几分钟到几小时。业内做提醒类 App(Todoist / TickTick / 日历)的
 * 标准结构都是:本地 AlarmManager 负责"准点响",推送只负责"告诉客户端该改排程了"。
 *
 * 因此这里从任务列表里把每条 remind_next_at 挂成系统闹钟。进程被杀、App 被清后台
 * 都不影响 —— 闹钟注册在系统里,到点由系统拉起我们的 BroadcastReceiver。
 *
 * 与推送的关系:两条路可能都把同一条提醒送到,靠 [NotifDedup] 按 msg_id 去重,
 * 谁先到谁生效。
 *
 * EN: local alarm scheduling — the PRIMARY delivery path; push only supplements
 * it. A reminder has to fire on time while offline, in airplane mode, during an
 * FCM outage and on GMS-less phones; FCM survives none of those, and even on a
 * good day Doze defers normal-priority messages. Every serious reminder app
 * (Todoist, TickTick, Calendar) is built the same way: AlarmManager rings, push
 * only tells the client its schedule changed. Both paths may deliver the same
 * reminder — [NotifDedup] collapses them by msg_id, first one wins.
 */
object ReminderAlarms {
    private const val TAG = "ReminderAlarms"

    /** 闹钟 PendingIntent 的 requestCode 基数,避开其它 PendingIntent 的取值。 */
    private const val REQUEST_BASE = 100_000

    private val json = Json { ignoreUnknownKeys = true }

    /** 落地的排程条目:开机后没有网络也要能凭它重挂闹钟。 */
    @Serializable
    data class Entry(val taskId: Long, val remindAtUtc: String, val content: String)

    /**
     * 用最新任务列表重建全部闹钟:先撤掉旧排程,再挂上仍在未来的提醒。
     * 每次 refreshTasks 之后调用,保证服务端改了时间/删了任务后本地跟着变。
     * EN: rebuild every alarm from the latest task list — cancel the old
     * schedule, then arm whatever is still in the future. Called after each
     * refreshTasks so server-side edits and deletions propagate locally.
     */
    fun sync(ctx: Context, tasks: List<TaskDto>) {
        val now = System.currentTimeMillis()
        val wanted = tasks.mapNotNull { t ->
            if (t.isDone || t.remindNextAt.isBlank()) return@mapNotNull null
            val at = Times.epochMillis(t.remindNextAt) ?: return@mapNotNull null
            if (at <= now) return@mapNotNull null // 已过期的交给服务端补发
            Entry(t.id, t.remindNextAt, t.content)
        }
        // 旧排程里已经不在新列表中的,闹钟要撤掉,否则删掉的任务还会响。
        val wantedIds = wanted.map { it.taskId }.toSet()
        for (old in load(ctx)) {
            if (old.taskId !in wantedIds) cancel(ctx, old.taskId)
        }
        save(ctx, wanted)
        for (e in wanted) arm(ctx, e)
        Log.i(TAG, "synced ${wanted.size} local alarm(s)")
    }

    /**
     * 用落地的排程重挂全部闹钟。开机、升级后调用 —— 系统重启会清空所有闹钟,
     * 而此时通常还没有网络,只能靠本地快照。
     * EN: re-arm every alarm from the persisted snapshot. Called after boot and
     * app update: a reboot clears all alarms and there is usually no network
     * yet, so the local snapshot is the only source.
     */
    fun rearmAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val entries = load(ctx).filter { (Times.epochMillis(it.remindAtUtc) ?: 0) > now }
        save(ctx, entries)
        for (e in entries) arm(ctx, e)
        Log.i(TAG, "re-armed ${entries.size} alarm(s) after boot/update")
    }

    /**
     * 挂一个 N 秒后的自检闹钟,走**完全相同**的 AlarmManager 路径。
     *
     * 存在的意义:提醒没响时,"闹钟没挂上"和"闹钟挂上了但被系统压制"这两种情况
     * 现象一模一样,修法却完全不同(前者是我们的 bug,后者要去 ROM 里放行)。
     * 按下按钮、锁屏等 30 秒,响了就说明闹钟机制本身是好的。
     *
     * 不落地到排程快照 —— 这是一次性的,不该在重启后复活。
     *
     * EN: arm a self-test alarm N seconds out through the exact same
     * AlarmManager path. When a reminder doesn't fire, "never scheduled" and
     * "scheduled but suppressed by the ROM" look identical from the outside yet
     * need opposite fixes (our bug vs. a ROM whitelist). Press, lock the screen,
     * wait 30s. Not persisted to the schedule snapshot — it is one-shot and must
     * not come back after a reboot.
     */
    fun scheduleSelfTest(ctx: Context, seconds: Int = 30) {
        val at = System.currentTimeMillis() + seconds * 1000L
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val i = Intent(ctx, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_FIRE + ":selftest"
            putExtra(ReminderAlarmReceiver.EXTRA_SELF_TEST, true)
        }
        val pi = PendingIntent.getBroadcast(
            ctx, SELF_TEST_REQUEST, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            if (canScheduleExact(am)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
            Log.i(TAG, "self-test alarm armed for +${seconds}s")
        } catch (e: Exception) {
            Log.w(TAG, "self-test alarm failed: ${e.message}")
        }
    }

    private const val SELF_TEST_REQUEST = 999_001

    /** 当前已挂上的闹钟数量(设置页诊断用)。 */
    fun scheduledCount(ctx: Context): Int = load(ctx).size

    /**
     * 从落地快照里找回某条任务的排程。闹钟广播的 extras 万一丢了(历史上的
     * FLAG_UPDATE_CURRENT 覆盖问题就会造成这种情况),接收端还能凭它恢复内容,
     * 而不是把一次真实的提醒静默丢掉。
     * EN: recover a task's entry from the persisted snapshot. If the alarm
     * broadcast's extras are ever missing (a FLAG_UPDATE_CURRENT clobber did
     * exactly that), the receiver can still recover the content instead of
     * silently dropping a real reminder.
     */
    fun entryFor(ctx: Context, taskId: Long): Entry? =
        load(ctx).firstOrNull { it.taskId == taskId }

    /** 下一条闹钟的触发时间(RFC3339 UTC),没有则返回空串。 */
    fun nextFireAt(ctx: Context): String =
        load(ctx).minByOrNull { Times.epochMillis(it.remindAtUtc) ?: Long.MAX_VALUE }
            ?.remindAtUtc.orEmpty()

    /**
     * 撤掉某条任务的闹钟(完成/删除/已响过之后)。
     *
     * **必须用 FLAG_NO_CREATE,不能用 FLAG_UPDATE_CURRENT。** 这里为了取消而构造的
     * PendingIntent 带的是空 extras(没有 text、没有 fire_at);UPDATE_CURRENT 会把
     * 这份空 extras **写进已存在的那个 PendingIntent**,于是那个还活着的闹钟到点时
     * 拿到的 text 是空的,接收端的 `text.isBlank()` 判断把它静默丢掉 —— 闹钟响了,
     * 用户什么也没看到。NO_CREATE 只取已存在的实例,不创建也不修改;取不到就说明本来
     * 没有闹钟,无需取消。
     *
     * EN: cancellation MUST use FLAG_NO_CREATE, never FLAG_UPDATE_CURRENT. The
     * PendingIntent built here carries empty extras (no text, no fire_at), and
     * UPDATE_CURRENT would write those empty extras INTO the existing
     * PendingIntent — so the still-live alarm would fire with a blank text and the
     * receiver's isBlank() guard would silently drop it: the alarm goes off and
     * the user sees nothing. NO_CREATE fetches the existing instance without
     * creating or mutating it; null simply means there was no alarm to cancel.
     */
    fun cancel(ctx: Context, taskId: Long) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val existing = PendingIntent.getBroadcast(
            ctx, REQUEST_BASE + taskId.toInt(), fireIntent(ctx, taskId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        am.cancel(existing)
        existing.cancel()
    }

    /**
     * 为某一条任务重挂闹钟(替换它原有的排程),并写进落地快照。
     *
     * 存在的理由是"从通知栏完成一条**循环**任务":那条路径不在 App 里,没有 refreshTasks 会跟着跑,
     * 而服务端已经把这条任务推进到了下一次。少了这一步,通知栏点完「完成」之后,下一次的本地闹钟
     * 一直是缺失的,要等用户下次打开 App 才会补上 —— 而本地闹钟是**主要**投递路径,FCM 只是补充,
     * 在国内 ROM 和无 GMS 的机子上更是唯一可靠的那条。也就是说:从通知栏勾掉今天的喝水,明天那次
     * 可能根本不会响。
     *
     * 时间取服务端算好并已经写入数据库的那个值,不在客户端重算 cron —— 两边各算一次就会有两个答案。
     *
     * EN: re-arm one task's alarm (replacing its existing schedule) and record it in the persisted
     * snapshot. It exists for "complete a RECURRING task from the notification": that path runs
     * outside the app, so no refreshTasks follows it, while the server has already advanced the task
     * to its next occurrence. Without this the next local alarm stays missing until the user happens
     * to open the app — and local alarms are the PRIMARY delivery path, with FCM only supplementing
     * it and being the unreliable one on Chinese ROMs and GMS-less handsets. In other words: tick off
     * today's water from the notification and tomorrow's might never ring.
     *
     * The time is the one the server computed and already stored, not a cron recomputed on the
     * client — two independent computations would eventually give two different answers.
     */
    fun rearmOne(ctx: Context, taskId: Long, remindAtUtc: String, content: String) {
        cancel(ctx, taskId)
        // 先判断能不能挂,再决定写不写快照。原来是反的:先 save 再判断,于是一个已经过去的时刻会在
        // 快照里留下一条**没有对应闹钟**的记录 —— 而 scheduledCount 数的就是快照,诊断因此会报出一个
        // 并不存在的闹钟。诊断撒谎比诊断缺失更糟:它会把排查引向完全错误的方向。
        // EN: decide first, then write the snapshot. This was the other way round — save, then decide —
        // so a past instant left a snapshot row with NO alarm behind it, and scheduledCount counts the
        // snapshot, so the diagnostics reported an alarm that did not exist. A lying diagnostic is worse
        // than a missing one: it points the investigation somewhere else entirely.
        val at = Times.epochMillis(remindAtUtc)
        if (at == null || at <= System.currentTimeMillis()) {
            save(ctx, load(ctx).filterNot { it.taskId == taskId })
            return
        }
        val entry = Entry(taskId, remindAtUtc, content)
        save(ctx, load(ctx).filterNot { it.taskId == taskId } + entry)
        arm(ctx, entry)
    }

    /** 从落地快照里移除某条任务(它已经响过或被处理掉了)。 */
    fun forget(ctx: Context, taskId: Long) {
        save(ctx, load(ctx).filterNot { it.taskId == taskId })
        cancel(ctx, taskId)
    }

    private fun arm(ctx: Context, e: Entry) {
        val at = Times.epochMillis(e.remindAtUtc) ?: return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(ctx, e)
        // setExactAndAllowWhileIdle 是唯一能穿透 Doze 的精确闹钟。没有精确闹钟
        // 权限时退回 setAndAllowWhileIdle:仍能穿透 Doze,但系统可能延后几分钟 ——
        // 迟到好过不到。
        // EN: setExactAndAllowWhileIdle is the only exact alarm that pierces
        // Doze. Without the exact-alarm permission fall back to the inexact
        // variant: still Doze-piercing, but the system may defer it by minutes —
        // late beats never.
        try {
            if (canScheduleExact(am)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                Log.w(TAG, "no exact-alarm permission; task ${e.taskId} falls back to inexact")
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (se: SecurityException) {
            // 权限在两次调用之间被撤销的竞态。
            Log.w(TAG, "exact alarm denied for task ${e.taskId}: ${se.message}")
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        }
    }

    /**
     * 快照里有多少条闹钟**在系统里仍然存在**。
     *
     * [scheduledCount] 数的是我们自己落盘的快照,它只能回答"我们打算挂几个",回答不了"系统里还剩几个"。
     * 这两者在国产 ROM 上会分叉:某些 ROM 在用户从任务列表里划掉应用时会连带清掉它的待触发闹钟,
     * 而快照留在原地不动。于是诊断显示"已挂 1 个"、闹钟其实早就没了,排查被引向完全错误的方向。
     *
     * 用 FLAG_NO_CREATE 问系统那个 PendingIntent 还在不在:在,说明我们挂的东西还活着;不在,说明它被
     * 外力清掉了。这不是完美的探针(公开 API 没有"列出我的闹钟"这种东西,PendingIntent 存在也不等于
     * 闹钟一定还在排程里),但"不存在"是一个**确定**的答案,而那正是需要抓住的那一侧。
     *
     * EN: how many snapshot entries STILL EXIST in the system. scheduledCount counts our own persisted
     * snapshot, which answers "how many did we intend to arm", not "how many survive". Those two diverge
     * on Chinese ROMs: some clear an app's pending alarms when the user swipes it out of recents, while
     * the snapshot stays put — so the diagnostics say "1 armed" long after the alarm is gone, pointing
     * the investigation somewhere else entirely.
     *
     * Asks the system with FLAG_NO_CREATE whether the PendingIntent is still there. Not a perfect probe
     * — there is no public "list my alarms" API, and a live PendingIntent does not prove the alarm is
     * still scheduled — but "absent" is a DEFINITE answer, and that is the side worth catching.
     */
    fun armedInSystem(ctx: Context): Int = load(ctx).count { existsInSystem(ctx, it.taskId) }

    private fun existsInSystem(ctx: Context, taskId: Long): Boolean =
        PendingIntent.getBroadcast(
            ctx, REQUEST_BASE + taskId.toInt(), fireIntent(ctx, taskId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) != null

    /** 系统是否允许我们挂精确闹钟(Android 12+ 起是可撤销的权限)。 */
    fun canScheduleExact(am: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()

    fun canScheduleExact(ctx: Context): Boolean =
        canScheduleExact(ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager)

    /**
     * 该任务闹钟的 Intent 骨架 —— 只含身份(component + action),不含 extras。
     * action 必须每条任务唯一:PendingIntent 的相等性**不看 extras**,只看
     * action/data/component/category,否则所有任务会共用同一个闹钟。
     * EN: the identity-only Intent for a task's alarm (component + action, no
     * extras). The action must be unique per task because PendingIntent equality
     * IGNORES extras and compares action/data/component/category — without it
     * every task would share one alarm.
     */
    private fun fireIntent(ctx: Context, taskId: Long): Intent =
        Intent(ctx, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_FIRE + ":" + taskId
        }

    private fun pendingIntent(ctx: Context, e: Entry): PendingIntent {
        val i = fireIntent(ctx, e.taskId).apply {
            putExtra(ReminderAlarmReceiver.EXTRA_TASK_ID, e.taskId)
            putExtra(ReminderAlarmReceiver.EXTRA_TEXT, e.content)
            putExtra(ReminderAlarmReceiver.EXTRA_FIRE_AT, e.remindAtUtc)
        }
        // UPDATE_CURRENT is right when ARMING — re-syncing an existing alarm should
        // refresh its extras. It is wrong when cancelling; see cancel().
        // 中文: UPDATE_CURRENT 用在**挂闹钟**时是对的 —— 重新同步已存在的闹钟就该刷新
        // 它的 extras。用在取消时是错的,见 cancel()。
        return PendingIntent.getBroadcast(
            ctx, REQUEST_BASE + e.taskId.toInt(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun load(ctx: Context): List<Entry> {
        val raw = Prefs.get(ctx, Prefs.KEY_ALARM_SCHEDULE)
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<Entry>>(raw) }.getOrElse { emptyList() }
    }

    private fun save(ctx: Context, entries: List<Entry>) {
        Prefs.put(ctx, Prefs.KEY_ALARM_SCHEDULE, json.encodeToString(entries))
    }
}
