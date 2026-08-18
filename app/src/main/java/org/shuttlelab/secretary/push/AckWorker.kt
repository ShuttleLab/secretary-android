package org.shuttlelab.secretary.push

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.shuttlelab.secretary.data.ApiClient
import org.shuttlelab.secretary.data.Prefs

/**
 * 把「本地闹钟已经提醒过这条了」这个 ack 送到服务端 —— **可靠地**。
 *
 * 为什么不能直接在广播接收器里发请求。`ReminderAlarmReceiver` 原来用 `goAsync()` + 一个协程直接
 * POST /push/ack。在一台会做深度清理的 ROM 上,那次请求经常**完成不了**:闹钟广播把进程拉起来、通知
 * 弹了出去,然后进程在 HTTP 往返结束之前就被回收,ack 随之丢失。
 *
 * 后果不是"少了一条日志",而是**用户为同一条提醒收到两次通知**:服务端收不到 ack,就认为本地闹钟没有
 * 送达,于是一分钟后把兜底推送发出去 —— 而那条推送由系统渲染,标题是 App 名,和 App 自己弹的那条并列
 * 躺在通知栏里。投递记录里的样子是:有 `push_queued`、有 `push_sent`,而**没有 `local_alarm`**。
 * 这个现象曾经把排查带偏很久:两条通知里的一条被误当成"唯一的那条",于是"本地闹钟没响"的结论被反复
 * 得出,而闹钟其实一直在响。
 *
 * WorkManager 解决的正是这一点:`enqueue` 只是一次**磁盘写入**,几毫秒就完成,之后即使进程立刻被杀,
 * 这个任务仍然存在,由系统在进程回来时执行。也就是说 ack 不再依赖"进程能活到请求返回"。
 *
 * 不用 expedited:minSdk 26,而 `setExpedited` 在 API 31 以下要求 worker 提供
 * `getForegroundInfo()`,否则直接抛异常 —— 为了赶那点提前量去挂一个前台通知,反而会在通知栏里多出
 * 一条东西,而这个 worker 的全部意义就是**少**一条通知。无约束的一次性任务在进程活着时通常会立刻跑。
 *
 * 失败返回 `retry`:ack 迟到仍然有用 —— 服务端的 ack 是个**墓碑**,晚到的 ack 会让那条推送根本不入队;
 * 即使推送已经发出去了,这条记录也让"本地闹钟到底有没有送达"在事后可查。
 *
 * EN: deliver the "the local alarm already alerted this one" ack to the server — RELIABLY.
 *
 * Why not just POST from the broadcast receiver. ReminderAlarmReceiver used goAsync() plus a coroutine
 * to POST /push/ack directly. On a ROM that deep-cleans, that request frequently never completes: the
 * alarm broadcast starts the process, the notification is posted, and the process is reclaimed before
 * the HTTP round trip finishes, losing the ack.
 *
 * The consequence is not a missing log row but the USER GETTING TWO NOTIFICATIONS for one reminder:
 * with no ack the server concludes the local alarm did not deliver, so a minute later it sends the
 * fallback push — system-rendered, titled with the app name — which sits in the shade beside the one
 * the app posted itself. In the delivery log it looks like push_queued and push_sent with NO
 * local_alarm row. That pattern misled an investigation for a long time: one of the two notifications
 * was taken for the only one, so "the local alarm never fired" kept being concluded while the alarm had
 * been firing all along.
 *
 * WorkManager fixes exactly that: enqueue is a DISK WRITE that completes in milliseconds, and the job
 * survives the process being killed immediately afterwards. The ack no longer depends on the process
 * outliving a network round trip.
 *
 * Not expedited: minSdk is 26 and setExpedited below API 31 requires the worker to supply
 * getForegroundInfo(), which throws otherwise — and hanging a foreground notification to gain a few
 * seconds would add an entry to the shade, when this worker exists to REMOVE one. An unconstrained
 * one-time job normally runs immediately while the process is alive.
 *
 * Returns retry on failure: a late ack is still useful. The server's ack is a TOMBSTONE, so one that
 * arrives late still stops the push from ever being queued — and even once the push has gone out, the
 * row makes "did the local alarm deliver this?" answerable after the fact.
 */
class AckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val c = applicationContext
        val msgId = inputData.getString(KEY_MSG_ID)?.takeIf { it.isNotBlank() } ?: return Result.success()
        if (!Prefs.isConfigured(c)) return Result.success()
        return try {
            ApiClient().ackPush(Prefs.DEFAULT_BASE_URL, Prefs.get(c, Prefs.KEY_API_KEY), msgId)
            Log.i(TAG, "acked $msgId; the server will skip the fallback push")
            Result.success()
        } catch (e: Exception) {
            // 离线或服务端不可达。retry 交给 WorkManager 退避重试;推送兜底照常发 —— 顶多多响一声,
            // 不会漏提醒,而这个方向的取舍一直是这样。
            // EN: offline or the server is unreachable. Retry with WorkManager's backoff; the fallback
            // push still goes out — one extra chime at worst, never a missed reminder, which is the
            // trade this direction has always made.
            Log.w(TAG, "ack $msgId failed, will retry: ${e.message}")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "AckWorker"
        private const val KEY_MSG_ID = "msg_id"

        /** 排入一次 ack。只写盘,不发请求 —— 所以调用方可以立刻返回、进程可以立刻被杀。 */
        fun enqueue(ctx: Context, msgId: String) {
            if (msgId.isBlank()) return
            val req = OneTimeWorkRequestBuilder<AckWorker>()
                .setInputData(Data.Builder().putString(KEY_MSG_ID, msgId).build())
                .build()
            WorkManager.getInstance(ctx).enqueue(req)
        }
    }
}
