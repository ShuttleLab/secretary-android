package org.shuttlelab.secretary.push

import android.content.Context
import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.shuttlelab.secretary.data.ApiClient
import org.shuttlelab.secretary.data.Prefs

/**
 * FCM 收件服务。
 *
 * 服务端发的是数据消息(不带 notification 字段,见 internal/fcm):
 *   {"type":"reminder","text":"⏰ ..."}
 * 数据消息即使 App 被杀/后台也会唤醒本服务,由我们决定弹什么通知、点了干嘛。
 * 普通通知消息在后台由系统直接展示,但我们不用它 —— 全部走数据消息,行为可控。
 *
 * EN: FCM message receiver. The server sends data messages only (see
 * internal/fcm): data messages wake this service even when the app is killed,
 * and we decide what to show and what a tap does.
 */
class MessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        // 先记一笔"消息确实到达了客户端",再做任何可能提前返回的判断。
        // 这一行是用来区分"FCM 没送到"和"送到了但没弹出"的 —— 之前这两种情况在客户端
        // 侧完全无法区分,只能靠推测,而推测已经错过好几轮。
        // EN: stamp "a message really reached the client" BEFORE any branch that
        // might return early. This line is what separates "FCM never delivered"
        // from "delivered but not shown" — previously indistinguishable from the
        // client side, and the guesses were wrong more than once.
        Prefs.stampEvent(this, Prefs.KEY_LAST_PUSH_RECV, "type=" + (data["type"] ?: "?"))
        // 同时打进 logcat:连上 adb 时不必翻界面就能看到消息是否到达,以及带了哪些键。
        // EN: also log it — with adb attached this shows whether the message
        // arrived, and which keys it carried, without digging through the UI.
        Log.i(TAG, "onMessageReceived from=${message.from} keys=${data.keys} notif=${message.notification != null}")
        when (data["type"]) {
            "reminder" -> {
                val text = data["text"] ?: return
                // task_id / msg_id 是新服务端才有的字段;旧服务端缺这两项时退回
                // 无操作按钮、不去重的老行为。
                // EN: task_id / msg_id only come from the newer server; fall back
                // to the old action-less, dedup-less behaviour when absent.
                NotificationHelper.showReminder(
                    this,
                    text = text,
                    taskId = data["task_id"]?.toLongOrNull() ?: -1L,
                    msgId = data["msg_id"].orEmpty(),
                )
            }
            else -> Log.w(TAG, "unknown FCM type: ${data["type"]}")
        }
    }

    /** Firebase 换 token(安装/卸载重装/清数据等)时:重新向服务器注册。 */
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        PushRegistrar.register(this, token)
    }

    companion object {
        private const val TAG = "MessagingService"
    }
}

// 把 FCM token 登记到服务器 /push/register,让调度器能推送到本机。
// EN: register this device's FCM token with the server so the scheduler can
// push reminders here. No-op until the user configures server + API key.
object PushRegistrar {
    fun register(ctx: Context, token: String) {
        if (!Prefs.isConfigured(ctx)) return
        val baseUrl = Prefs.DEFAULT_BASE_URL
        val apiKey = Prefs.get(ctx, Prefs.KEY_API_KEY)
        val name = Prefs.get(ctx, Prefs.KEY_DEVICE_NAME).ifBlank { Prefs.defaultDeviceName() }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ApiClient().registerPush(baseUrl, apiKey, token, name)
                Log.i(TAG, "push registered: ${Prefs.shortKey(apiKey)}")
                Prefs.put(ctx, Prefs.KEY_PUSH_STATUS, "ok@" + stamp() + " …" + token.takeLast(8))
            } catch (e: Exception) {
                Log.w(TAG, "push register failed: ${e.message}")
                Prefs.put(ctx, Prefs.KEY_PUSH_STATUS, "failed@" + stamp() + " " + (e.message ?: "?"))
            }
        }
    }

    private fun stamp(): String = java.time.LocalTime.now()
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))

    /** App 启动时调用:拉一次当前 token 并登记。 */
    fun registerOnStart(ctx: Context) {
        if (!Prefs.isConfigured(ctx)) {
            Prefs.put(ctx, Prefs.KEY_PUSH_STATUS, "not logged in / 未登录")
            return
        }
        com.google.firebase.messaging.FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { register(ctx, it) }
                } else {
                    // 取不到 token = 这台设备上 FCM 根本不可用(典型是无 Google 服务的
                    // 国内机型)。这不是错误,只是提醒完全落到本地闹钟那条路上 ——
                    // 而本地闹钟本来就是主通道,不依赖推送,所以这里除了记一笔诊断
                    // 什么都不用做。
                    // (以前这里会自动打开常驻保活服务;那个服务已删除,见 Upkeep.kt。)
                    // EN: no token means FCM is unavailable on this device at all
                    // (typically a GMS-less handset). Not an error — reminders simply
                    // fall entirely to the local alarms, which are the primary path
                    // anyway and never needed push. Nothing to do but record it.
                    // (This used to auto-enable the resident keep-alive service; that
                    // service is gone — see Upkeep.kt.)
                    Log.w(TAG, "fcm token fetch failed: ${task.exception?.message}")
                    Prefs.put(
                        ctx, Prefs.KEY_PUSH_STATUS,
                        "no FCM token / 取不到 token: " + (task.exception?.message ?: "?"),
                    )
                }
            }
    }

    private const val TAG = "PushRegistrar"
}
