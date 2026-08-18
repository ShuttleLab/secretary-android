package org.shuttlelab.secretary.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.shuttlelab.secretary.data.Prefs

/**
 * 开机/升级后重挂本地提醒闹钟,并拉起保活服务(仅当用户已配置过)。
 *
 * 重挂闹钟是这里最要紧的一件事:系统重启会清空所有 AlarmManager 排程,不重挂的话
 * 开机之后到下一次打开 App 之间的所有提醒全部丢失。此时通常还没有网络,所以只能
 * 依赖 [ReminderAlarms] 落地的本地快照。
 *
 * EN: re-arm the local reminder alarms after a boot or app update, and restart
 * the keep-alive service. Re-arming is the important part: a reboot clears every
 * AlarmManager schedule, so without it every reminder between boot and the next
 * app launch is lost. There is usually no network yet, hence the persisted
 * snapshot in [ReminderAlarms].
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> if (Prefs.isConfigured(ctx)) {
                ReminderAlarms.rearmAll(ctx)
                Upkeep.ensure(ctx)
            }
        }
    }
}
