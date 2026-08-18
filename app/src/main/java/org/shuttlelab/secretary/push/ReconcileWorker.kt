package org.shuttlelab.secretary.push

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.shuttlelab.secretary.data.ApiClient
import org.shuttlelab.secretary.data.Prefs

/**
 * 周期性兜底任务(15 分钟一次):
 *  1. **重建本地闹钟排程** —— 提醒的主通道是本地闹钟,而排程只在 App 前台刷新任务
 *     时才更新。用户几天不开 App、或提醒是在网页/其他设备上改的,本地排程就会过时。
 *     这里定期拉一次任务重新挂闹钟,让排程自愈,不依赖用户打开 App。
 *  2. 把最新 FCM token 重新登记到服务器(万一启动时注册失败或 token 变更);
 *  3. 失败不重试 —— 这只是兜底,下个周期再来。
 *
 * EN: periodic (15 min) fallback. Most importantly it REBUILDS THE LOCAL ALARM
 * SCHEDULE: local alarms are the primary reminder path, but the schedule is only
 * refreshed while the app is in the foreground, so it goes stale if the user
 * doesn't open the app for days or edits a reminder elsewhere. Re-fetching here
 * makes the schedule self-healing. It also re-registers the FCM token. Failures
 * are not retried; the next cycle picks it up.
 */
class ReconcileWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!Prefs.isConfigured(c)) return Result.success()
        val baseUrl = Prefs.DEFAULT_BASE_URL
        val apiKey = Prefs.get(c, Prefs.KEY_API_KEY)
        val api = ApiClient()

        // 闹钟排程自愈。与推送注册分开 try:任一失败都不该拖累另一个,尤其是无 GMS
        // 的机型永远取不到 token,那时闹钟才是唯一的提醒通道,更不能被牵连。
        // EN: self-heal the alarm schedule in its own try — neither step should
        // drag the other down. On GMS-less devices the token fetch always fails,
        // and there the alarms are the ONLY reminder path.
        try {
            val tasks = api.listTasks(baseUrl, apiKey, status = "open").tasks
            ReminderAlarms.sync(c, tasks)
        } catch (e: Exception) {
            Log.w("ReconcileWorker", "alarm resync failed: ${e.message}")
            // 拉不到任务(断网等)时,至少按本地快照重挂一遍。
            ReminderAlarms.rearmAll(c)
        }

        try {
            // 拉一次 token 并登记。
            val token = com.google.firebase.messaging.FirebaseMessaging.getInstance().token.await()
            api.registerPush(
                baseUrl, apiKey, token,
                Prefs.get(c, Prefs.KEY_DEVICE_NAME).ifBlank { Prefs.defaultDeviceName() },
            )
        } catch (e: Exception) {
            Log.w("ReconcileWorker", "push re-register failed: ${e.message}")
        }
        return Result.success()
    }
}

// 极小的 await 帮助:把 Task 包成 suspend。用 addOnCompleteListener 覆盖
// 成功/失败两个分支,并跳过已取消的 continuation(避免取消竞态下 resume
// 抛异常)。
// EN: tiny suspend wrapper over a GMS Task; addOnCompleteListener covers both
// branches and isActive guards against resuming a cancelled continuation.
private suspend fun com.google.android.gms.tasks.Task<String>.await(): String =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                if (cont.isActive) cont.resume(task.result)
            } else {
                if (cont.isActive) cont.resumeWithException(task.exception ?: RuntimeException("fcm token failed"))
            }
        }
    }
