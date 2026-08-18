package org.shuttlelab.secretary.push

import android.content.Context
import org.shuttlelab.secretary.data.Prefs

/**
 * 提醒去重:同一条提醒现在有两条送达路径(本地闹钟 + FCM 推送),而推送本身也可能
 * 重复投递 —— 服务端推送超时但 FCM 其实已接收时,下个 tick 会用同一个 msg_id 重发。
 * 不去重的话用户会为同一件事被叫醒两次。
 *
 * msg_id 由服务端生成,形如 `<taskId>@<计划触发时间>`,重试之间保持不变
 * (见服务端 im.Reminder.MsgID)。本地闹钟按同样的规则自己拼一个,两条路径因此
 * 能互相认出对方。
 *
 * 存储:SharedPreferences 里一段有界的、逗号分隔的 id 列表。用 Prefs 而不是内存,
 * 是因为 FCM 数据消息可能拉起一个全新进程 —— 内存里的记录那时是空的。
 *
 * EN: reminder dedup. The same reminder can now arrive twice (local alarm + FCM
 * push), and push itself can be redelivered — when a send times out after FCM
 * already accepted it, the next tick re-sends with the same msg_id. Without
 * dedup the user gets woken twice for one thing.
 *
 * msg_id comes from the server as `<taskId>@<scheduled fire time>` and is stable
 * across retries (see im.Reminder.MsgID); the local alarm builds the same key,
 * so the two paths recognise each other. Stored in SharedPreferences rather than
 * memory because an FCM data message can spawn a brand-new process.
 */
object NotifDedup {
    /** 记住最近多少条。提醒频率很低,50 条足够覆盖任何合理的重复窗口。 */
    private const val MAX_REMEMBERED = 50

    /**
     * 登记一条提醒;返回 true 表示这是第一次见到、应当提示用户,
     * false 表示已经提示过、这次要丢弃。
     * EN: record a delivery; true = first sighting, alert the user. false =
     * already alerted, drop this one.
     */
    @Synchronized
    fun markFresh(ctx: Context, msgId: String): Boolean {
        if (msgId.isBlank()) return true // 没有 id 就无从去重,宁可提醒也不要漏
        val seen = Prefs.get(ctx, Prefs.KEY_SEEN_MSG_IDS)
            .split(',')
            .filter { it.isNotBlank() }
        if (msgId in seen) return false
        val kept = (seen + msgId).takeLast(MAX_REMEMBERED)
        Prefs.put(ctx, Prefs.KEY_SEEN_MSG_IDS, kept.joinToString(","))
        return true
    }

    /** 本地闹钟侧按服务端同样的规则拼 msg_id,好让两条路径互相去重。 */
    fun msgId(taskId: Long, fireAtUtc: String): String = "$taskId@$fireAtUtc"
}
