package org.shuttlelab.secretary.push

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 15 分钟一次的周期对账:重建本地闹钟排程 + 重新登记 FCM token。
 * EN: the 15-minute reconciliation — rebuild the local alarm schedule and
 * re-register the FCM token.
 */
object ReconcileScheduler {
    private const val WORK_NAME = "secretary_reconcile"

    fun schedule(ctx: Context) {
        // 15 分钟不是我们选的数字,而是 WorkManager 周期任务的**硬性下限**
        // (PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS);传更小的值会被静默
        // 提到 15 分钟。想更频繁只能自己用 AlarmManager 轮询,而那要拿三倍的唤醒
        // 次数去换一次罕见自愈的新鲜度 —— 提醒本身不依赖这个对账(闹钟早就挂好了),
        // 不值得。
        //
        // **不加网络约束** —— 曾经加过,理由是"这个任务全是网络活",而那个理由是错的,
        // 而且它依赖的前提已经被实测推翻。
        //
        // 这个任务里有一步**不需要网络**:拉任务失败时的 `ReminderAlarms.rearmAll`,它只读本地
        // 快照再重挂闹钟。而旧注释接着写道"提醒本身不依赖这个对账(闹钟早就挂好了)" ——
        // 在一加 ColorOS 上实测的结果是:**闹钟并没有还挂着**。同一台机器上对照测两次,唯一区别
        // 是怎么离开 App:按 Home 键留在后台,3 分钟后的提醒准点触发;**从任务列表把 App 划掉**,
        // 同一种提醒一次都没触发,而 `最近闹钟触发` 里那个任务的记录从未出现过。这类 ROM 在
        // "划掉应用"时会做深度清理,连带清掉它待触发的闹钟 —— 而 AlarmManager 的闹钟本该活在系统
        // 的闹钟表里、与进程存亡无关。
        //
        // 于是这个周期任务从"可有可无的对账"变成了**闹钟被清掉之后唯一的自愈路径**,而那条自愈
        // 恰好不需要网络。用网络约束把它整个挡在门外,等于在最需要它的场景里把它关掉。
        // 省下的那点电(离线醒来、读一次 SharedPreferences、调几次 AlarmManager)远不值一条漏掉的提醒。
        // 两段网络活各有自己的 try/catch,离线时会快速失败,不会拖累重挂。
        //
        // EN: NO network constraint. There used to be one, justified as "every step here is network
        // work" — which was wrong, and whose follow-on premise has since been falsified by measurement.
        // One step needs no network at all: ReminderAlarms.rearmAll, the fallback when the task fetch
        // fails, which only reads the local snapshot and re-arms. And the old comment went on to say
        // "reminders don't depend on this reconcile (the alarms are already armed)" — measured on a
        // OnePlus running ColorOS, they are NOT. Two controlled runs on the same device differing only
        // in how the app was left: Home key, still in recents → a 3-minute reminder fired on time;
        // SWIPED OUT OF RECENTS → the same kind of reminder never fired at all, and that task's entry
        // never appeared in "last alarm fired". ROMs of this class deep-clean a swiped-away app and take
        // its pending alarms with it — though an AlarmManager alarm is supposed to live in the system's
        // alarm table, independent of the process.
        //
        // That turns this periodic job from an optional reconcile into the ONLY self-heal after alarms
        // are cleared — and that self-heal happens to need no network. Gating the whole job on
        // connectivity switched it off precisely where it was needed. The battery it saved (waking
        // offline, one SharedPreferences read, a few AlarmManager calls) is worth far less than one
        // missed reminder. Both network steps have their own try/catch and fail fast offline.
        //
        // EN: 15 minutes is not our choice — it is WorkManager's hard floor for
        // periodic work (MIN_PERIODIC_INTERVAL_MILLIS); a smaller value is silently
        // raised to it. Going more often would mean polling via AlarmManager
        // ourselves, trading three times the wakeups for a slightly fresher rare
        // self-heal — reminders don't depend on this reconcile (the alarms are
        // already armed), so it isn't worth it. The network constraint is added
        // because every step here is network work; without it the job wakes up
        // offline, fails and waits for the next cycle, burning battery for nothing.
        val req = PeriodicWorkRequestBuilder<ReconcileWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            // UPDATE rather than KEEP: with KEEP an already-enqueued job from an
            // older app version keeps its old parameters forever, so this new
            // constraint would never reach existing installs.
            // 中文: 用 UPDATE 而不是 KEEP —— KEEP 会让老版本入队的任务永远保留旧参数,
            // 这条新加的约束就永远到不了存量安装上。
            WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req,
        )
    }
}

/**
 * 后台维护的统一入口。
 *
 * 这里曾经还会拉起一个常驻前台服务(KeepAliveService),**已彻底删除**,原因有两条:
 *
 *  1. **它对提醒送达没有贡献,实测双向证实。** 提醒由 AlarmManager 闹钟触发,而闹钟
 *     登记在**系统的**闹钟表里,到点由系统拉起我们的进程 —— 把 App 从多任务划掉、
 *     服务关闭,30 秒自检照样触发。反方向也验证过:在那几轮提醒完全收不到的测试里,
 *     「运行中」那条常驻通知一直挂着,前台服务活得好好的,提醒还是没到 —— 真正拦住
 *     它的是 ROM 的冻结策略和白名单,前台服务挡不住。
 *  2. **它是 Google Play 的政策风险。** FOREGROUND_SERVICE_SPECIAL_USE 需要在后台
 *     提交用途说明并接受人工审核,而"保持常驻好让后台投递工作"恰好接近 Google 明确
 *     拒绝的那类理由(specialUse 不是用来绕过后台限制的)。
 *
 * 删掉它顺带去掉了 FOREGROUND_SERVICE、FOREGROUND_SERVICE_SPECIAL_USE、WAKE_LOCK
 * 三个权限和一条用户划不掉的常驻通知。**不要再加回来** —— 想让提醒可靠,该做的是把
 * 电池白名单和 ROM 的自启动开关引导到位(见 SetupScreen),不是常驻一个进程。
 *
 * EN: single entry point for background upkeep. It used to also start a resident
 * foreground service (KeepAliveService), now REMOVED for two reasons. First, it
 * contributed nothing to reminder delivery, shown in both directions: alarms live
 * in the SYSTEM's alarm table and the system starts our process for them (the 30s
 * self-test fires with the app swiped away and the service off), while during the
 * rounds where reminders never arrived the "running" notification was up the whole
 * time — the service was alive and the ROM's freeze policy blocked them anyway.
 * Second, it was Play policy exposure: FOREGROUND_SERVICE_SPECIAL_USE needs a
 * human-reviewed declaration, and "stay resident so background delivery works" is
 * close to the justification Google explicitly rejects for that type. Removing it
 * also dropped FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE and WAKE_LOCK,
 * plus an ongoing notification the user could not dismiss. Do not bring it back —
 * the way to make reminders reliable is guiding the battery exemption and the ROM
 * auto-start switches (see SetupScreen), not pinning a process.
 */
object Upkeep {
    fun ensure(ctx: Context) {
        ReconcileScheduler.schedule(ctx)
    }
}
