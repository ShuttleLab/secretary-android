package org.shuttlelab.secretary.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.data.Times

/**
 * 本地闹钟到点:直接弹提醒通知,完全不依赖网络。
 * 这条路径在离线、飞行模式、FCM 故障、无 GMS 机型上都能工作,是提醒的主通道。
 * EN: the local alarm fired — post the reminder, no network involved. This path
 * works offline, in airplane mode, during an FCM outage and on GMS-less phones;
 * it is the primary delivery channel.
 */
class ReminderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 记一笔"闹钟确实触发了"。区分"闹钟没被系统触发(被 ROM 压制)"和"触发了但通知
        // 没弹出" —— 这两种现象一样、修法相反,之前只能靠推测。
        // EN: stamp "the alarm really fired". Separates "never triggered by the
        // system (ROM suppression)" from "triggered but the notification didn't
        // show" — identical symptoms, opposite fixes, previously only guessable.
        // 同时记下**它本该什么时候响**。
        //
        // 只记"哪个任务、什么时候响的",回答不了这次排查里最要紧的问题:一个设在两分钟后的闹钟在
        // 35 秒后就触发了 —— 是我们**挂错了时间**,还是我们挂对了、而系统**提前触发**了?这两者的修法
        // 完全相反,而只有把"计划时刻"和"实际时刻"并排放在一起才能分开。计划时刻就在 intent 的
        // EXTRA_FIRE_AT 里,是挂闹钟时写进去的那一个,取它不需要任何新状态。
        //
        // EN: also stamp WHEN IT WAS SUPPOSED TO FIRE. Recording only "which task, and when it fired"
        // cannot answer the question this investigation turns on: an alarm set two minutes out fired
        // after 35 seconds — did we ARM THE WRONG TIME, or arm the right one and have the system fire it
        // EARLY? Those need opposite fixes, and only the scheduled and actual instants side by side
        // separate them. The scheduled one is already in the intent's EXTRA_FIRE_AT, written when the
        // alarm was armed, so reading it needs no new state.
        val plannedUtc = intent.getStringExtra(EXTRA_FIRE_AT).orEmpty()
        Prefs.stampEvent(
            context, Prefs.KEY_LAST_ALARM_FIRED,
            if (intent.getBooleanExtra(EXTRA_SELF_TEST, false)) {
                "(self-test)"
            } else {
                // 偏差用**同一个时钟**直接算,不比较两个格式化后的字符串。
                //
                // 上一版把计划时刻按**账号**时区格式化,而 stampEvent 里的触发时刻用的是 LocalTime.now()
                // (**设备**默认时区)。两者只要不一致,这个读数就会凭空多出一个整小时的偏移,而它要回答的
                // 恰恰是"差了几秒" —— 一个用来做时间取证的读数,自己却带着一个时区歧义。
                // 直接用毫秒相减:一个时钟、零个时区、答案就是那个数。
                //
                // EN: compute the delta from ONE clock rather than comparing two formatted strings. The
                // previous version formatted the planned instant in the ACCOUNT timezone while
                // stampEvent's fire time uses LocalTime.now() — the DEVICE default zone. Any mismatch
                // between them injects a whole-hour offset into a readout whose entire job is "how many
                // seconds apart", leaving a time-forensics readout carrying a timezone ambiguity of its
                // own. Subtracting millis uses one clock, no timezone, and yields the number directly.
                val id = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                val plannedMs = Times.epochMillis(plannedUtc)
                if (plannedMs == null) {
                    "task $id (planned ?)"
                } else {
                    val deltaSec = (System.currentTimeMillis() - plannedMs) / 1000
                    val how = when {
                        deltaSec < -1 -> "${-deltaSec}s EARLY"
                        deltaSec > 1 -> "${deltaSec}s late"
                        else -> "on time"
                    }
                    "task $id $how (planned $plannedUtc)"
                }
            },
        )
        // 自检闹钟:证明 AlarmManager 这条路本身是通的。收到了就说明闹钟机制没问题,
        // 提醒不响的原因在别处;收不到就是被系统压制,需要去 ROM 里放行。
        // EN: self-test alarm — proves the AlarmManager path itself works. If this
        // arrives, the mechanism is fine and a missing reminder is caused by
        // something else; if it never arrives, the ROM is suppressing us.
        if (intent.getBooleanExtra(EXTRA_SELF_TEST, false)) {
            Log.i(TAG, "self-test alarm fired")
            NotificationHelper.showReminder(
                context,
                text = "✅ " + Lang.t(
                    "Local alarm test fired — AlarmManager works on this device.",
                    "本地闹钟自检已触发 —— 这台设备上 AlarmManager 是正常的。",
                ),
            )
            return
        }
        // task id 只能从 action 或 extras 拿;内容则优先用 extras,缺失时回落到落地
        // 排程快照。以前这里是"extras 里没 text 就静默 return",于是任何把 extras 弄丢
        // 的问题都表现为"闹钟明明响了,用户什么也没看到"——最难查的一类症状。
        // EN: the task id comes from the extras; the content prefers the extras but
        // falls back to the persisted schedule. This used to return silently when
        // the text extra was missing, so anything that lost the extras presented as
        // "the alarm fired and the user saw nothing" — the hardest symptom to chase.
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        if (taskId < 0) {
            Log.w(TAG, "alarm with no task id; ignoring")
            return
        }
        val fallback = ReminderAlarms.entryFor(context, taskId)
        val text = intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?: fallback?.content.orEmpty()
        val fireAt = intent.getStringExtra(EXTRA_FIRE_AT)?.takeIf { it.isNotBlank() }
            ?: fallback?.remindAtUtc.orEmpty()
        if (text.isBlank()) {
            Log.w(TAG, "alarm for task $taskId has no text in extras OR snapshot; ignoring")
            return
        }
        Log.i(TAG, "local alarm fired for task $taskId")
        val msgId = NotifDedup.msgId(taskId, fireAt)
        NotificationHelper.showReminder(
            context,
            text = "⏰ $text",
            taskId = taskId,
            msgId = msgId,
        )
        // 已经响过就从落地排程里摘掉,避免开机后又把过去的闹钟挂回来。
        ReminderAlarms.forget(context, taskId)
        // 告诉服务端"这条已经在本地提醒过了",让它丢弃排队中的兜底推送。不 ack 的话
        // 推送会在几十秒后到达、替换掉刚弹的这条通知,用户为同一件事听到两声。
        // 用 goAsync 把广播生命周期延长到请求结束(网络请求在 onReceive 返回后就会
        // 被系统掐断)。
        // EN: tell the server this one was already delivered locally so it drops
        // the queued fallback push; without the ack it arrives half a minute later,
        // replaces the notification just posted and chimes twice for one reminder.
        // goAsync extends the receiver's life across the request, which would
        // otherwise be killed the moment onReceive returns.
        ackToServer(context.applicationContext, msgId)
    }

    /**
     * 告诉服务端"这条已经在本地提醒过了",让它丢弃排队中的兜底推送。
     *
     * 交给 WorkManager,**不在这里直接发请求**。原来是 `goAsync()` + 协程当场 POST,而在会做深度清理的
     * ROM 上那次请求经常完成不了:通知弹出去了,进程在 HTTP 往返结束前就被回收,ack 丢失。后果不是少一行
     * 日志,而是**用户为同一条提醒收到两次通知** —— 服务端收不到 ack 就认为本地闹钟没送达,一分钟后把
     * 兜底推送发出来,由系统渲染、标题是 App 名,和我们刚弹的那条并排躺在通知栏里。
     * `AckWorker.enqueue` 只写一次盘,几毫秒返回,之后进程随时可以被杀 —— 任务还在。详见 AckWorker。
     *
     * EN: tell the server this one was already delivered locally so it drops the queued fallback push.
     * Handed to WorkManager rather than POSTed here. This used to be goAsync() plus a coroutine doing
     * the request inline, and on a deep-cleaning ROM that request frequently never completed: the
     * notification went out and the process was reclaimed before the round trip finished, losing the
     * ack. The consequence is not a missing log row but the USER GETTING TWO NOTIFICATIONS for one
     * reminder — with no ack the server sends the fallback push a minute later, system-rendered and
     * titled with the app name, sitting beside the one just posted. AckWorker.enqueue is a single disk
     * write returning in milliseconds, after which the process can die at any moment and the job
     * survives. See AckWorker.
     */
    private fun ackToServer(ctx: Context, msgId: String) {
        if (!Prefs.isConfigured(ctx)) return
        AckWorker.enqueue(ctx, msgId)
    }

    companion object {
        private const val TAG = "ReminderAlarm"
        const val ACTION_FIRE = "org.shuttlelab.secretary.ALARM_FIRE"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_TEXT = "text"
        const val EXTRA_FIRE_AT = "fire_at"
        const val EXTRA_SELF_TEST = "self_test"
    }
}
