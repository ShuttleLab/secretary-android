package org.shuttlelab.secretary.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「有人在 App 界面之外改了任务」的进程内信号。
 *
 * 存在的理由:通知栏的「已完成 / 稍后提醒」走的是 `ReminderActionReceiver`,一个广播接收器 ——
 * 它**碰不到 ViewModel**。于是在 App 正开着的时候从通知栏勾掉一条任务,服务端已经改了、通知也
 * 收掉了,而 App 里那一行**还在原地**,要等用户把 App 切走再切回来(`onAppResume` → `refreshTasks`)
 * 才消失。用户看到的就是"点了没反应,好像卡在等网络"。
 *
 * 接收器和 App 运行在**同一个进程**里,所以缺的并不是跨进程通信,只是一个谁都能看到的信号位。
 * 这里就是那一位:接收器在操作成功后 `bump()`,界面观察 [version] 并重新拉取。
 *
 * 为什么不做成事件总线或 LocalBroadcastManager:这里要表达的全部内容就是"脏了,去重新拉一次",
 * 一个自增整数已经足够,而且它天然合并多次变化 —— 连点两下不会触发两次刷新。
 *
 * 用 `mutableStateOf` 而不是 StateFlow:全项目的界面状态都是 Compose state(见 SecretaryViewModel),
 * 为一个整数引入另一套订阅机制不值得。它可以在任意线程写,快照系统会处理。
 *
 * EN: an in-process "something changed the tasks from outside the UI" signal.
 *
 * Why it exists: the notification's Complete / Snooze actions run in ReminderActionReceiver, a
 * broadcast receiver with no access to the ViewModel. So ticking a task off from the notification while
 * the app is open left the server updated and the notification dismissed, while the row in the app
 * stayed exactly where it was until the user switched away and back (onAppResume → refreshTasks). What
 * that looks like is "I tapped it and nothing happened, it seems stuck on the network".
 *
 * The receiver and the app share ONE process, so what was missing is not IPC but a flag both can see.
 * This is that flag: the receiver bumps it after the action succeeds, the UI observes [version] and
 * refetches.
 *
 * Not an event bus or LocalBroadcastManager: the entire message is "dirty, go refetch", which a
 * monotonic counter carries — and it coalesces by nature, so two quick taps cause one refresh.
 *
 * mutableStateOf rather than a StateFlow because every piece of UI state in this project is Compose
 * state (see SecretaryViewModel); a second subscription mechanism for one integer is not worth it. It
 * can be written from any thread — the snapshot system handles that.
 */
object TaskChanged {
    var version by mutableStateOf(0)
        private set

    /** 通知栏动作成功后调用。App 在前台时界面会跟着刷新;不在前台时什么都不会发生,而 `onAppResume` 本来就会刷。 */
    fun bump() {
        version++
    }
}
