package org.shuttlelab.secretary.push

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.shuttlelab.secretary.data.ApiClient
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.data.TaskChanged
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 通知上的操作按钮:「完成」和「稍后提醒」。
 *
 * 提醒类 App 最高频的两个动作,直接在通知栏完成,不用打开 App —— 这是业内标准做法
 * (服务端的 /tasks/{id}/complete 与 /tasks/{id}/snooze 早就有了,只是一直没人调)。
 *
 * BroadcastReceiver 的 onReceive 必须很快返回,而这两个动作都要发网络请求,
 * 所以用 goAsync() 把生命周期延长到请求结束。
 *
 * EN: the Complete / Snooze actions on a reminder notification — the two most
 * frequent interactions for a reminder app, handled from the shade without
 * opening the app. (The server has had /complete and /snooze all along; nothing
 * called them.) onReceive must return promptly but both actions need a network
 * round trip, so goAsync() extends the receiver's lifetime until it finishes.
 */
class ReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        if (taskId < 0) return
        val action = intent.action ?: return
        val ctx = context.applicationContext
        // 广播可能落在一个全新进程里,Lang 还没初始化过,toast 会是英文。
        Lang.init(ctx)

        // 先把通知收掉,给用户即时反馈;网络请求在后台继续。
        // 必须带 tag 取消 —— 通知是用 notify(tag, id, …) 投递的(与系统渲染的推送
        // 共用 tag 以便折叠),只按 id 取消对不上,通知会留在栏里。
        // EN: cancel with the tag — the notification was posted via
        // notify(tag, id, …) (sharing the tag with the system-rendered push so
        // the two collapse), so cancelling by id alone misses it.
        if (notifId >= 0) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(intent.getStringExtra(EXTRA_NOTIF_TAG), notifId)
        }
        // 任务正文只存在于本地闹钟快照里(通知的 Intent 不带它),而 forget() 会把那条记录删掉 ——
        // 所以要在撤销之前先取出来。循环任务重挂下一次闹钟时需要它。
        // EN: the task text lives only in the local alarm snapshot (the notification Intent does not
        // carry it) and forget() deletes that record — so read it BEFORE cancelling. Re-arming a
        // recurring task's next alarm needs it.
        val text = ReminderAlarms.entryFor(ctx, taskId)?.content ?: ""

        // 本地闹钟也要撤,否则任务已完成/已推迟,旧闹钟还会再响一次。
        ReminderAlarms.forget(ctx, taskId)

        if (!Prefs.isConfigured(ctx)) {
            Log.w(TAG, "not logged in; dropping action $action")
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = ApiClient()
                val baseUrl = Prefs.DEFAULT_BASE_URL
                val apiKey = Prefs.get(ctx, Prefs.KEY_API_KEY)
                when (action) {
                    ACTION_COMPLETE -> {
                        val res = api.completeTask(baseUrl, apiKey, taskId)
                        // 循环任务完成的是**本次**,服务端已经把它推进到下一次 —— 所以要把上面
                        // forget() 撤掉的本地闹钟按新时间重新挂上。这条路径在 App 之外,后面没有
                        // refreshTasks 会补,少了这一步,下一次的本地闹钟会一直缺失到用户下次打开
                        // App。而本地闹钟是主要投递路径:结果就是从通知栏勾掉今天这次,明天那次
                        // 可能根本不响。
                        // EN: completing a recurring task completes THIS OCCURRENCE; the server has
                        // already advanced it, so the local alarm that forget() just dropped has to be
                        // re-armed at the new time. This path runs outside the app with no refreshTasks
                        // to follow it, so without this the next local alarm stays missing until the
                        // user happens to open the app — and local alarms are the primary delivery
                        // path, so ticking today's occurrence from the notification could mean
                        // tomorrow's never rings.
                        if (res.recurring && res.remindNextAt.isNotBlank()) {
                            ReminderAlarms.rearmOne(ctx, taskId, res.remindNextAt, text)
                            toast(ctx, Lang.t("Done for now", "本次已完成"))
                        } else {
                            toast(ctx, Lang.t("Done", "已完成"))
                        }
                        // 让正在前台的界面立刻跟上。这个接收器碰不到 ViewModel,少了这一步,
                        // App 开着时点通知栏的「已完成」,那一行会一直留在待办里不动 ——
                        // 看起来就像"点了没反应"。
                        // EN: let a foreground UI catch up at once. This receiver cannot reach the
                        // ViewModel, and without this the row stays in the todo list while the app is
                        // open — which reads as "I tapped it and nothing happened".
                        TaskChanged.bump()
                    }
                    ACTION_SNOOZE, ACTION_SNOOZE_LONG -> {
                        val mins = if (action == ACTION_SNOOZE_LONG) SNOOZE_LONG_MINUTES else SNOOZE_MINUTES
                        val at = Instant.now().plus(mins, ChronoUnit.MINUTES).toString()
                        api.snoozeTask(baseUrl, apiKey, taskId, at)
                        // 推迟之后必须把本地闹钟按新时间挂回去。上面的 forget() 撤掉了它,而这条路径
                        // 在 App 之外,后面没有 refreshTasks 会补 —— 结果"推迟 10 分钟"只剩服务端推送
                        // 一条路,而本地闹钟才是主要路径。在拦 FCM 的 ROM 上,那一下推迟等于**取消**。
                        // 时间用本地算出的这个 at:它就是刚刚发给服务端、服务端存下来的那个值。
                        // EN: after snoozing, the local alarm has to go back at the new time. forget()
                        // above dropped it, and this path runs outside the app with no refreshTasks to
                        // follow — so "snooze 10 minutes" would be left with the server push as its only
                        // route, while the local alarm is the primary one. On a ROM that blocks FCM, that
                        // snooze is a CANCEL. The time is the `at` computed here: it is the exact value
                        // just sent to and stored by the server.
                        ReminderAlarms.rearmOne(ctx, taskId, at, text)
                        TaskChanged.bump()
                        toast(
                            ctx,
                            if (mins >= 60) Lang.t("Snoozed 1 hour", "已推迟 1 小时")
                            else Lang.t("Snoozed $mins min", "已推迟 $mins 分钟"),
                        )
                    }
                    else -> Log.w(TAG, "unknown action $action")
                }
            } catch (e: Exception) {
                // 失败不静默:用户以为点完就生效了,得让他知道没成。
                Log.w(TAG, "action $action on task $taskId failed: ${e.message}")
                toast(ctx, Lang.t("Action failed, open the app", "操作失败,请打开 App 重试"))
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun toast(ctx: Context, msg: String) = withContext(Dispatchers.Main) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "ReminderAction"
        const val ACTION_COMPLETE = "org.shuttlelab.secretary.ACTION_COMPLETE"
        const val ACTION_SNOOZE = "org.shuttlelab.secretary.ACTION_SNOOZE"

        /**
         * 「推迟 1 小时」是**独立的 action**,而不是同一个 ACTION_SNOOZE 配不同的 extra。
         *
         * PendingIntent 的相等性只看 requestCode 与 Intent.filterEquals(action/data/component),
         * **完全忽略 extras**。所以"同 action + 不同 extras"两个按钮能否各自保留自己的分钟数,
         * 完全取决于 requestCode 有没有分开 —— 一旦哪天有人改动编号方案让它们撞上,
         * FLAG_UPDATE_CURRENT 会让后建的 extras 覆盖先建的,于是「推迟10分钟」静默变成 1 小时。
         * 这类 bug 在本项目已经出过一次(两条提醒的「完成」按钮撞 requestCode,点 A 完成了 B)。
         * 让 action 本身就不同,filterEquals 直接把它们区分开,不再只依赖编号纪律。
         *
         * EN: "snooze 1 hour" is its own ACTION rather than ACTION_SNOOZE with a different extra.
         * PendingIntent equality compares only requestCode and Intent.filterEquals
         * (action/data/component) and IGNORES extras entirely, so whether two same-action buttons
         * keep their own minute counts rests solely on their request codes staying apart — and
         * the day someone reworks the numbering so they collide, FLAG_UPDATE_CURRENT lets the
         * later button's extras overwrite the earlier one's and "snooze 10 min" silently becomes
         * an hour. That class of bug already happened here once (two reminders' Complete buttons
         * shared a request code, so Done on A completed B). Distinct actions make filterEquals
         * separate them, instead of relying on numbering discipline alone.
         */
        const val ACTION_SNOOZE_LONG = "org.shuttlelab.secretary.ACTION_SNOOZE_LONG"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_NOTIF_ID = "notif_id"
        const val EXTRA_NOTIF_TAG = "notif_tag"
        const val SNOOZE_MINUTES = 10L
        const val SNOOZE_LONG_MINUTES = 60L
    }
}
