package org.shuttlelab.secretary.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * 未完成任务列表的本地快照,**只用于离线只读展示**。
 *
 * 这一条是对"服务端是唯一数据源、客户端不落库"这个原则的**有意破例**,范围被刻意压到最小:
 *
 *  - 只缓存未完成任务(待办页要看的那一份)。不缓存已完成归档 —— 归档是"回头查"的东西,
 *    离线时看不到它不影响任何当下的判断。聊天有它自己的快照,见本文件下方的 [ChatCache]。
 *  - **只读**。离线时待办页进入只读态:不能完成、不能删、不能编辑、不能新建。因此不存在
 *    "本地改动 vs 服务端改动"的合并问题 —— 那个问题没有好答案,而绕开它的代价只是离线时
 *    少一些能力,那是可以接受的。
 *  - 界面必须**明说这是离线数据以及最后同步时间**。一份没有标注的陈旧列表比空列表更坏:
 *    空列表至少不会骗人,而一份看起来正常、实际是三天前的待办会让用户漏掉真实的变更。
 *
 * 关于明文存储:任务内容以明文存在应用私有的 SharedPreferences 里,和 API key 不同(那个走
 * SecureStore 加密)。理由不是"任务内容不重要",而是**它本来就已经明文落地了** ——
 * [Prefs.KEY_ALARM_SCHEDULE] 为了让 BootReceiver 在无网络时重挂闹钟,一直在存任务 id、
 * 提醒时间和正文。只加密这一份、留着那一份,是自欺欺人。要改就两份一起改。
 *
 * EN: a local snapshot of the open task list, for OFFLINE READ-ONLY display. This is a
 * deliberate exception to "the server is the only source of truth and the client keeps no
 * database", kept as narrow as possible: only open tasks (what the Todo screen shows), never the
 * completed archive — an archive is for looking things up later, and not seeing it offline changes
 * no decision being made now. Chat has its own snapshot, [ChatCache] below. Read-only, so the Todo screen goes read-only while offline —
 * no completing, deleting, editing or creating — which means the local-vs-server merge problem
 * simply never arises, and that problem has no good answer while the cost of sidestepping it is
 * merely reduced capability offline; and the UI must SAY that the data is offline and when it
 * last synced, because an unlabelled stale list is worse than an empty one — an empty list
 * cannot mislead, whereas a plausible-looking three-day-old list makes people miss real changes.
 *
 * On plaintext storage: task content sits unencrypted in app-private SharedPreferences, unlike
 * the API key which goes through SecureStore. Not because task content does not matter, but
 * because it is ALREADY persisted in the clear — [Prefs.KEY_ALARM_SCHEDULE] has always stored
 * task ids, fire times and body text so BootReceiver can re-arm alarms without network.
 * Encrypting this copy while leaving that one is theatre. If it should be encrypted, both must
 * change together.
 */
object TaskCache {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 保存当前列表。**内容与"最后同步时刻"是分开的两件事**,这里只写内容。
     *
     * 为什么必须分开:快照是**写穿**的 —— 每一次 tasks 变化都会落盘,包括"完成一条任务"这种
     * 乐观更新。如果这里顺手把时间戳也刷成现在,那么一次纯本地的乐观更新就会让界面上的
     * "最后同步于 X" 变成刚刚 —— 而根本没有和服务端同步过任何东西。那是在最需要诚实的地方
     * 撒谎:用户看那个时间戳,正是为了判断这份数据还值不值得信。
     *
     * EN: persist the current list. The CONTENT and the LAST-SYNCED time are two separate things,
     * and this writes only the content. They have to be separate because the snapshot is
     * write-through: every change to tasks is persisted, including an optimistic "completed this
     * one". If this also stamped the time, a purely local optimistic update would make the UI's
     * "last synced at X" read as just now — while nothing had synced with the server at all. That
     * is a lie in the one place honesty matters: the user reads that timestamp precisely to judge
     * whether the data is still worth trusting.
     */
    fun save(ctx: Context, tasks: List<TaskDto>) {
        runCatching { Prefs.put(ctx, Prefs.KEY_TASK_CACHE, json.encodeToString(tasks)) }
    }

    /** 记下"刚刚成功与服务端同步过"。只有真的拉取成功才调用。 */
    fun markSynced(ctx: Context) {
        runCatching { Prefs.put(ctx, Prefs.KEY_TASK_CACHE_AT, Instant.now().toString()) }
    }

    /** 读取快照;没有或解析失败返回空表。 */
    fun load(ctx: Context): List<TaskDto> {
        val raw = Prefs.get(ctx, Prefs.KEY_TASK_CACHE)
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<TaskDto>>(raw) }.getOrElse { emptyList() }
    }

    /** 最后一次成功同步的时刻(RFC3339 UTC);没有则为空串。 */
    fun savedAt(ctx: Context): String = Prefs.get(ctx, Prefs.KEY_TASK_CACHE_AT)

    /**
     * 清除快照。退出登录与删除账号时必须调用 —— 这是账号数据,不能在换人登录之后还留在
     * 设备上给下一个人看。
     * EN: drop the snapshot. Must be called on logout and account deletion — this is account
     * data and must not survive for whoever logs in next.
     */
    fun clear(ctx: Context) {
        Prefs.remove(ctx, Prefs.KEY_TASK_CACHE)
        Prefs.remove(ctx, Prefs.KEY_TASK_CACHE_AT)
    }
}

/**
 * 聊天记录的本地快照,同样**只用于离线只读展示**。
 *
 * 与 [TaskCache] 同一套理由和同样的边界,区别只在离线时禁用的是"发送"而不是"编辑":发出去的话
 * 需要服务端跑 agent 才有回复,离线时排队等以后再发毫无意义 —— 那条消息的价值在于**当时**得到
 * 回应,几小时后自动发出去只会得到一个用户已经不在等的答案。所以离线时输入框直接禁用并说明原因。
 *
 * 只缓存最近一页(拉取回来多少就存多少),不缓存分页翻上去的全部历史:离线时能看到"刚才聊了什么"
 * 是有用的,而把整部聊天史搬到设备上是另一件事,也把明文落盘的范围扩大到没有必要的程度。
 *
 * EN: a local snapshot of the chat, also for OFFLINE READ-ONLY display. Same reasoning and the same
 * boundary as [TaskCache]; the only difference is that what gets disabled offline is SENDING rather
 * than editing. A sent message needs the server to run the agent before there is any reply, so
 * queueing one to go out later is pointless — the value of that message is a response AT THE TIME,
 * and delivering it hours later earns an answer nobody is waiting for any more. So the input is
 * disabled with the reason stated.
 *
 * Only the most recent page is cached (whatever the last fetch returned), not the full paged-back
 * history: seeing "what we just talked about" while offline is useful, whereas moving an entire
 * conversation history onto the device is a different feature and widens what sits in plaintext
 * further than necessary.
 */
object ChatCache {
    private val json = Json { ignoreUnknownKeys = true }

    fun save(ctx: Context, messages: List<MessageDto>) {
        runCatching { Prefs.put(ctx, Prefs.KEY_CHAT_CACHE, json.encodeToString(messages)) }
    }

    fun markSynced(ctx: Context) {
        runCatching { Prefs.put(ctx, Prefs.KEY_CHAT_CACHE_AT, Instant.now().toString()) }
    }

    fun load(ctx: Context): List<MessageDto> {
        val raw = Prefs.get(ctx, Prefs.KEY_CHAT_CACHE)
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<MessageDto>>(raw) }.getOrElse { emptyList() }
    }

    fun savedAt(ctx: Context): String = Prefs.get(ctx, Prefs.KEY_CHAT_CACHE_AT)

    /** 与 [TaskCache.clear] 同理:这是账号数据,退出登录与删号时必须清除。 */
    fun clear(ctx: Context) {
        Prefs.remove(ctx, Prefs.KEY_CHAT_CACHE)
        Prefs.remove(ctx, Prefs.KEY_CHAT_CACHE_AT)
    }
}
