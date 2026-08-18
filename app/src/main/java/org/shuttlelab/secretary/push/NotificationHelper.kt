package org.shuttlelab.secretary.push

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import org.shuttlelab.secretary.MainActivity
import org.shuttlelab.secretary.R
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs

// 提醒通知:统一渠道 + 点击打开 App。
// EN: reminder notifications — one channel, tap opens the app.
object NotificationHelper {
    private const val TAG = "NotificationHelper"

    /**
     * 提醒渠道 ID。**版本化是唯一能改通知策略的手段**,原因有两条,都不可绕过:
     *
     *  1. 渠道一旦创建,声音/震动就锁死 —— 再次 createNotificationChannel 只会
     *     更新 name/description/group,importance 只能调低,setSound /
     *     enableVibration 一律被忽略。
     *  2. **删除后用同一个 ID 重建不是"重来一次"** —— 系统保留已删除渠道的记录
     *     (防刷屏),重建时把旧渠道连同它原来的静音设置一起"复活",新配置被丢弃。
     *     旧代码在这里做删除+重建来"恢复铃声",实际上永远恢复不了,反而是
     *     "提醒消失"(95cda81)的根源。
     *
     * 所以:**只能删除旧 ID,绝不重建旧 ID**;要换策略就上一个从未用过的新 ID。
     *
     * EN: versioned channel ID — this is the ONLY way to change notification
     * policy. (1) A channel's sound/vibration lock at creation; later
     * createNotificationChannel calls only update name/description/group and
     * may lower importance. (2) Deleting and recreating the SAME id does not
     * start over: Android keeps deleted channels on record and *restores the
     * old settings* (including a muted state), discarding the new config. The
     * old delete-then-recreate "restore sound" logic could therefore never
     * work, and caused the vanished-reminders bug. Delete legacy ids, never
     * recreate them; move to a fresh id instead.
     */
    const val CHANNEL_ID = "reminders_v3"

    /**
     * 历史渠道:只清理,绝不重建(重建同 ID 会复活旧的静音设置)。
     * "keepalive" 是常驻保活服务的状态渠道,服务已删除,渠道也要一并清掉,
     * 否则老用户的系统通知设置里会一直挂着一个再也不会用到的类别。
     * EN: legacy channels — delete, never recreate. "keepalive" belonged to the
     * removed resident service; drop it too, or existing installs keep an orphan
     * category in their system notification settings forever.
     */
    private val LEGACY_CHANNEL_IDS = listOf("reminders", "reminders_v2", "keepalive")

    /**
     * 提醒通知 ID 的基数。**每条提醒必须有独立 ID** —— 以前所有提醒都用同一个
     * 固定 ID,同时到期两条时后一条直接覆盖前一条,用户只看得到最后一条。
     * ID 由 task id 派生,同一任务重复投递会自然覆盖(这正是我们要的)。
     * EN: base for reminder notification ids. Every reminder needs its own id —
     * the previous fixed id meant simultaneous reminders overwrote each other
     * and the user only ever saw the last one. Derived from the task id, so a
     * repeat delivery of the SAME task correctly replaces its own notification.
     */
    private const val NOTIF_ID_BASE = 10_000
    private const val NOTIF_ID_SPAN = 100_000

    /** 没有 task id 的提醒(旧版服务端)退回这个固定 ID。 */
    const val NOTIF_ID = 1001

    private const val GROUP_REMINDERS = "org.shuttlelab.secretary.REMINDERS"
    private const val GROUP_SUMMARY_ID = 9999

    /** task id → 稳定且不与状态通知冲突的通知 ID。 */
    private fun notifIdFor(taskId: Long): Int =
        if (taskId < 0) NOTIF_ID else NOTIF_ID_BASE + (taskId % NOTIF_ID_SPAN).toInt()

    /**
     * 通知栏 tag,与服务端 `notifTag` 一致(`sec-reminder-<taskId>`)。
     *
     * 同一条提醒有两条送达路径:推送带 notification 块、由**系统**渲染(App 在后台
     * 时不会调用 onMessageReceived,所以我们无从登记去重);本地闹钟到点由我们自己
     * 弹。两边用同一个 tag,就能在投递前查出"系统已经弹过了",避免为一件事响两次。
     *
     * EN: shade tag, matching the server's notifTag. One reminder has two
     * delivery paths — the push's notification block rendered by the SYSTEM
     * (onMessageReceived is not called while backgrounded, so we never learn of
     * it) and our own local alarm. A shared tag lets us detect "the system
     * already posted this" before adding a second alert for one reminder.
     */
    private fun notifTag(taskId: Long): String? =
        if (taskId < 0) null else "sec-reminder-$taskId"

    /**
     * 系统是否已经为这条提醒弹过通知(推送先到的情况)。
     * getActiveNotifications 只能看到本应用自己的通知,所以这个检查是安全的。
     * EN: has the system already posted this reminder (push arrived first)?
     * getActiveNotifications only exposes our own app's notifications.
     */
    private fun alreadyPosted(nm: NotificationManager, tag: String?): Boolean {
        if (tag == null) return false
        return runCatching { nm.activeNotifications.any { it.tag == tag } }.getOrDefault(false)
    }

    private fun actionIntent(ctx: Context, action: String, taskId: Long, notifId: Int, tag: String?): PendingIntent {
        val i = Intent(ctx, ReminderActionReceiver::class.java).apply {
            this.action = action
            putExtra(ReminderActionReceiver.EXTRA_TASK_ID, taskId)
            putExtra(ReminderActionReceiver.EXTRA_NOTIF_ID, notifId)
            // tag 必须一起传:通知是用 notify(tag, id, …) 投递的,只按 id 取消不掉。
            putExtra(ReminderActionReceiver.EXTRA_NOTIF_TAG, tag)
        }
        // requestCode 必须在 (任务 × 操作) 上唯一。PendingIntent 的相等性只看
        // requestCode 与 Intent 的 filterEquals(action/data/component) —— extras
        // 不参与。两条提醒的「完成」按钮 action、component 全一样,只要 requestCode
        // 撞上,FLAG_UPDATE_CURRENT 就会用后者的 extras 覆盖前者,点 A 的完成把 B
        // 给完成了。这里用 2n / 2n+1 严格分区,不能用 hashCode 之类可能为负、
        // 取模后区间重叠的算法。
        // EN: the request code must be unique per (task × action). PendingIntent
        // equality compares requestCode + Intent.filterEquals (action / data /
        // component) and IGNORES extras, so two reminders' Complete buttons are
        // otherwise identical — a colliding request code lets FLAG_UPDATE_CURRENT
        // overwrite one's extras with the other's, and tapping Done on A
        // completes B. Strict 2n / 2n+1 partitioning; never a hashCode-derived
        // offset (can be negative, and the ranges overlap).
        // 三个动作 → 三个互不重叠的编号槽位。加动作时**必须**同时加宽这里的基数:
        // 留着 *2 再塞第三个动作,就等于让它和另一个动作共用编号。
        // EN: three actions, three non-overlapping slots. Widening the base is mandatory when an
        // action is added: leaving *2 and slotting in a third means sharing a code with another.
        val requestCode = when (action) {
            ReminderActionReceiver.ACTION_COMPLETE -> notifId * 3
            ReminderActionReceiver.ACTION_SNOOZE -> notifId * 3 + 1
            else -> notifId * 3 + 2
        }
        return PendingIntent.getBroadcast(
            ctx, requestCode, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 分组摘要:让多条提醒在系统里折叠成一组。 */
    private fun summaryNotification(ctx: Context): Notification =
        NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_secretary)
            .setContentTitle(Lang.t("Reminders", "提醒"))
            .setGroup(GROUP_REMINDERS)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

    /**
     * 提醒渠道:高优先级 + 显式铃声 + 震动。渠道已存在时 createNotificationChannel
     * 是无害的空操作(只更新名称/描述),所以可以反复调用。
     *
     * 注意:这里**不再**尝试"修复"被降级的渠道 —— 代码改不了已存在渠道的声音,
     * 删除重建又会复活旧设置。渠道被用户或 ROM 静音时只能引导用户去系统设置改,
     * 见 [reminderChannelSilent] 与设置页的入口。
     *
     * EN: the reminders channel — high importance, explicit sound + vibration.
     * Re-calling this is a harmless no-op once the channel exists. It no longer
     * tries to "repair" a downgraded channel: code cannot change an existing
     * channel's sound, and delete+recreate resurrects the old settings. When a
     * channel is muted the only fix is the system settings UI.
     */
    fun ensureReminderChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // 旧渠道只删不建,避免系统设置里出现多个"提醒"类别。
        for (old in LEGACY_CHANNEL_IDS) {
            if (nm.getNotificationChannel(old) != null) {
                android.util.Log.i(TAG, "removing legacy channel $old")
                nm.deleteNotificationChannel(old)
            }
        }
        val reminder = NotificationChannel(CHANNEL_ID, "提醒 / Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "任务提醒与回复 / task reminders and replies"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400)
            enableLights(true)
            setSound(
                Settings.System.DEFAULT_NOTIFICATION_URI,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        nm.createNotificationChannel(reminder)
    }

    /** 建通知渠道(仅在已获得通知权限时调用)。现在只有提醒渠道一个。 */
    fun ensureChannels(ctx: Context) {
        ensureReminderChannel(ctx)
    }

    /**
     * 提醒渠道当前是否发不出声(被用户或 ROM 降级/静音)。设置页据此显示修复引导 ——
     * 这种状态代码无法自行修正,只能让用户去系统设置里改。
     * EN: is the reminders channel currently silent (user- or ROM-downgraded)?
     * The app cannot fix this itself, so Settings surfaces a link instead.
     */
    /** 提醒渠道的 importance;渠道不存在返回 null(设置页诊断用)。 */
    fun reminderChannelImportance(ctx: Context): Int? {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.getNotificationChannel(CHANNEL_ID)?.importance
    }

    /** 提醒渠道是否配了声音(设置页诊断用)。 */
    fun reminderChannelHasSound(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.getNotificationChannel(CHANNEL_ID)?.sound != null
    }

    /**
     * 渠道的声音是否是被 **ROM** 清空的(而不是用户自己调静音的)。
     *
     * 区分依据:我们建渠道时一定带了 sound,所以 AOSP 不可能产出"importance 正常 +
     * sound 为空"这个组合 —— 只有 ROM 的应用级铃声总开关写穿进来才会造成。反之
     * importance 被降到 DEFAULT 以下,几乎只可能是用户在系统界面上手动设成了「静默」。
     *
     * 这个区分决定了默认(AUTO)状态下要不要替用户发声:ROM 抹掉的该补,用户自己选的
     * 静默必须尊重。
     *
     * EN: was the channel's sound cleared by the ROM rather than silenced by the
     * user? We always create the channel with a sound, so AOSP cannot produce
     * healthy-importance + null-sound — only a ROM's app-level sound switch can.
     * A downgraded importance, by contrast, is almost always the user picking
     * "silent" in system settings. This distinction decides whether AUTO speaks up:
     * cover for the ROM, respect the user.
     */
    fun reminderSoundClearedByRom(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = nm.getNotificationChannel(CHANNEL_ID) ?: return false
        return ch.importance >= NotificationManager.IMPORTANCE_DEFAULT && ch.sound == null
    }

    fun reminderChannelSilent(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = nm.getNotificationChannel(CHANNEL_ID) ?: return false
        return ch.importance < NotificationManager.IMPORTANCE_DEFAULT || ch.sound == null
    }

    /**
     * 弹一条提醒通知。
     *
     * @param taskId 关联任务;>= 0 时通知带「完成」「稍后提醒」操作并可深链过去。
     * @param msgId  去重键(服务端下发或本地闹钟自拼);已提示过的直接丢弃。
     *
     * EN: post a reminder. taskId >= 0 adds the Complete / Snooze actions and a
     * deep link to the task; msgId collapses duplicate deliveries.
     */
    fun showReminder(ctx: Context, text: String, taskId: Long = -1L, msgId: String = "") {
        // 提醒常常送到一个刚被拉起的全新进程(FCM data 消息 / 本地闹钟广播),
        // 那时 MainActivity 从未运行过,Lang.current 还是默认的英文 —— 中文用户会
        // 看到英文的通知标题和按钮。这里补一次初始化。
        // EN: reminders often land in a brand-new process (FCM data message or
        // alarm broadcast) where MainActivity never ran, so Lang.current is still
        // the English default and a Chinese user would get English notification
        // text. Initialise it here.
        Lang.init(ctx)
        // 同一条提醒现在有两条送达路径(本地闹钟 + 推送),推送本身也可能重投,
        // 所以先去重再弹,避免为同一件事叫醒用户两次。
        //
        // 去重只对**绑定了任务**的提醒有意义。没有任务的通知(测试推送、闹钟自检)
        // 是一次性诊断消息,它们的 msg_id 不随内容变化 —— 旧服务端给测试推送发的就是
        // 恒定的 "-1@",按它去重会导致只有第一条能弹出、之后全部静默丢弃,让诊断功能
        // 恰好在最需要它的时候看起来是坏的。所以无任务时直接跳过去重。
        //
        // EN: dedup only makes sense for TASK-BOUND reminders. Notifications
        // without a task (test push, alarm self-test) are one-off diagnostics
        // whose msg_id doesn't vary — an older server sends a constant "-1@" for
        // test pushes, and deduping on that shows the first one and silently drops
        // every one after, making the diagnostic look broken precisely when it is
        // needed. Skip dedup when there is no task.
        if (taskId >= 0 && !NotifDedup.markFresh(ctx, msgId)) {
            android.util.Log.i(TAG, "duplicate reminder $msgId dropped")
            return
        }
        // 冷启动兜底:FCM data 消息可能拉起全新进程直达 MessagingService,此时
        // 渠道未必创建过(如清应用数据后);channel 未创建时 notify 会静默丢弃。
        ensureReminderChannel(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = notifIdFor(taskId)
        val tag = notifTag(taskId)
        // 推送的 notification 块由系统渲染时不经过我们,msgId 去重登记不到 —— 只能
        // 在投递前直接问系统"这条是不是已经在通知栏里了"。
        // EN: when the push's notification block is rendered by the system it
        // bypasses us entirely, so msgId dedup never sees it; ask the system
        // directly whether this reminder is already in the shade.
        if (alreadyPosted(nm, tag)) {
            android.util.Log.i(TAG, "reminder $tag already in the shade; not posting again")
            return
        }

        // 点击深链到该任务;没有 task id 就退回打开首页。
        val open = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (taskId >= 0) {
                action = MainActivity.ACTION_OPEN_TASK
                putExtra(MainActivity.EXTRA_TASK_ID, taskId)
            }
        }
        val pi = PendingIntent.getActivity(
            ctx, notifId, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_secretary)
            .setContentTitle(Lang.t("Reminder", "提醒"))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setGroup(GROUP_REMINDERS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        if (taskId >= 0) {
            builder.addAction(
                0, Lang.t("Done", "完成"),
                actionIntent(ctx, ReminderActionReceiver.ACTION_COMPLETE, taskId, notifId, tag),
            )
            builder.addAction(
                0,
                Lang.t("Snooze ${ReminderActionReceiver.SNOOZE_MINUTES}m", "推迟${ReminderActionReceiver.SNOOZE_MINUTES}分钟"),
                actionIntent(ctx, ReminderActionReceiver.ACTION_SNOOZE, taskId, notifId, tag),
            )
            // 第二档推迟。App 里有四档,通知栏只能放三个按钮(第四个起会被系统折叠或丢掉),
            // 所以取"再等一会儿"和"这半天先别烦我"这两种最常见的意图,其余留给 App。
            // EN: a second snooze step. The app offers four, but a notification holds three
            // actions before the system starts collapsing or dropping them — so these are the two
            // most common intents ("a bit longer" and "not for a while"), the rest stay in the app.
            builder.addAction(
                0,
                Lang.t("Snooze 1h", "推迟1小时"),
                actionIntent(ctx, ReminderActionReceiver.ACTION_SNOOZE_LONG, taskId, notifId, tag),
            )
        }
        try {
            // 投递前记录渠道状态:渠道缺失/被降级是"收不到通知"的常见原因,
            // 日志有助于区分"推送没到"与"渠道被丢弃"。
            // EN: log the channel state before posting — a missing/degraded
            // channel is the usual reason a reminder silently disappears.
            val ch = nm.getNotificationChannel(CHANNEL_ID)
            if (ch == null) {
                android.util.Log.w(TAG, "reminders channel MISSING before notify!")
            } else {
                android.util.Log.i(TAG, "notify on $CHANNEL_ID (importance=${ch.importance}, id=$notifId)")
            }
            // 带 tag 投递:与系统渲染的推送共用同一个 tag,后到的替换先到的,
            // 而不是在通知栏里叠成两条。
            nm.notify(tag, notifId, builder.build())
            // 分组摘要:多条提醒时系统折叠成一组,而不是刷屏。
            nm.notify(GROUP_SUMMARY_ID, summaryNotification(ctx))
        } catch (e: SecurityException) {
            // Android 13+ 未授予通知权限:静默丢弃(提醒仍可从 App 内看到)
            android.util.Log.w(TAG, "notify blocked (permission?): ${e.message}")
        }
        // 部分 ROM 的 App 级"铃声/震动"总开关默认关闭,系统渠道不发声;开启
        // 「强制提示音」后由 App 自己播铃 + 震动,绕开 ROM 开关。
        //
        // 关键:只在渠道**确实发不出声**时才补。渠道能响的时候再补一遍,用户会听到
        // 两声 —— 开关的本意是"系统不响时兜底",不是"永远多响一次"。
        //
        // EN: some ROMs mute an app via an app-level master toggle the app cannot
        // change; "force sound" makes the app play the ringtone itself. Only do
        // it when the channel genuinely cannot make a sound — doubling up on a
        // working channel makes every reminder chime twice, and the setting means
        // "cover for a silent system", not "always add one more".
        when (Prefs.forceSoundMode(ctx)) {
            // 显式开启:任何静音状态都补,包括用户自己把渠道设成静默 —— 他已经明确
            // 表示"我就是要响"。
            Prefs.ForceSound.ON -> if (reminderChannelSilent(ctx)) playFallbackSound(ctx)
            // 默认:只在"渠道被 ROM 清空声音"时补。区分开的理由见 reminderSoundClearedByRom。
            Prefs.ForceSound.AUTO -> if (reminderSoundClearedByRom(ctx)) playFallbackSound(ctx)
            Prefs.ForceSound.OFF -> {}
        }
    }

    /** 播系统默认通知铃 + 震动(强制提示音开关开启时调用)。 */
    private fun playFallbackSound(ctx: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri != null) {
                RingtoneManager.getRingtone(ctx, uri)?.play()
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "fallback ringtone failed: ${e.message}")
        }
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                ctx.getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Vibrator::class.java)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator?.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(400)
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "fallback vibrate failed: ${e.message}")
        }
    }
}
