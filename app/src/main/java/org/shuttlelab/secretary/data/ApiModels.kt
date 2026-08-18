package org.shuttlelab.secretary.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// 与服务端 internal/api 的 JSON 形态一一对应(UTC RFC3339 时间)。
// EN: mirrors the server's wire shapes (times are RFC3339 UTC).

@Serializable
data class TaskDto(
    val id: Long = 0,
    val content: String = "",
    val status: String = "open",           // "open" | "done"
    @SerialName("remind_next_at") val remindNextAt: String = "",
    val cron: String = "",
    val reminded: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("completed_at") val completedAt: String = "",
    @SerialName("last_fired_at") val lastFiredAt: String = "",
) {
    val isDone: Boolean get() = status == "done"
}

/**
 * 一条日志:用户**已经做过**的事。
 *
 * 与已完成任务的区别不在界面上(两者都答"我做了什么",所以在同一页显示),而在这两个字段:
 *
 *  - [occurredAt] 是"事情发生的时刻",**可以回填** —— 所以"上周三我做完了 X"今天也能记下来。
 *    已完成任务的 completedAt 永远大约是"现在",它记的是"我什么时候点了完成"。
 *  - [tags] 是分类。任务没有标签,它有的是提醒计划。
 *
 * EN: one journal entry — something the user has ALREADY done. What separates it from a completed
 * task is not the UI (both answer "what did I do", so they share one screen) but these two fields:
 * occurredAt is when it HAPPENED and is backdatable, so "last Wednesday I finished X" is recordable
 * today, whereas a task's completedAt is always roughly now — it records when Done was tapped; and
 * tags, which tasks do not have (what a task has instead is a reminder schedule).
 */
@Serializable
data class JournalDto(
    val id: Long = 0,
    val content: String = "",
    val tags: List<String> = emptyList(),
    @SerialName("occurred_at") val occurredAt: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class JournalListDto(
    val entries: List<JournalDto> = emptyList(),
    val total: Int = 0,
)

/** 新建/修改日志的请求体。空字段表示"不改"。 */
@Serializable
data class JournalForm(
    val content: String? = null,
    val tags: List<String>? = null,
    @SerialName("occurred_at") val occurredAt: String? = null,
)

@Serializable
data class MessageDto(
    val id: Long = 0,
    val role: String = "user",             // "user" | "assistant"
    val content: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class MeUserDto(
    val id: Long = 0,
    val platform: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("is_disabled") val isDisabled: Boolean = false,
)

@Serializable
data class MeDto(val user: MeUserDto, val timezone: String = "")

@Serializable
data class TaskListDto(
    val tasks: List<TaskDto> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
    val status: String = "open",
)

@Serializable
data class MessagesDto(val messages: List<MessageDto> = emptyList())

@Serializable
data class ChatDto(val reply: String = "")

@Serializable
data class DeletedDto(val ok: Boolean = true, val deleted: Long = 0)

// 重置申请的响应:服务端刻意用同一句话覆盖"账号不存在""没有渠道""已发送",客户端原样展示。
// EN: the reset-request response. The server deliberately uses one message for "no such account",
// "no channel" and "sent"; the client shows it verbatim rather than interpreting it.
@Serializable
data class ResetRequestDto(val ok: Boolean = true, val message: String = "")

@Serializable
data class OkDto(val ok: Boolean = true, val timezone: String? = null)

/**
 * 「完成任务」的响应。
 *
 * [recurring] 为真表示这条任务**没有**离开待办:完成的是本次,任务已经推进到 [remindNextAt]。
 * 客户端是乐观移除的,所以它必须知道这件事 —— 否则它会把一条其实仍然未完成的循环任务从列表里
 * 丢掉,而用户要到下一次刷新才发现它又回来了。
 *
 * EN: the response to completing a task. recurring = true means the task did NOT leave the todo
 * list: this occurrence was completed and the task has advanced to remindNextAt. The client removes
 * the row optimistically, so it has to be told — otherwise it drops a recurring task that is in fact
 * still open, and the user only sees it reappear on the next refresh.
 */
@Serializable
data class CompleteDto(
    val ok: Boolean = true,
    val recurring: Boolean = false,
    @SerialName("remind_next_at") val remindNextAt: String = "",
)

// 登录/注册请求:用户名 + 密码 + 设备名(服务端用它命名设备 key)。
// timezone:手机当前时区(IANA 名),登录后账号时区跟随设备,而非服务器默认。
// replace_key:本设备之前的 key(重装未退出时),服务端登录成功后撤销它。
// EN: login/register body — username + password + device name (the server names
// the device key with it). timezone: the device's IANA zone, so the account
// follows the phone. replace_key: the key this device held before (e.g. after
// a reinstall without logout); the server revokes it on success.
@Serializable
data class AuthRequestDto(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String = "",
    val timezone: String = "",
    @SerialName("replace_key") val replaceKey: String = "",
)

// 登录/注册响应:一次性返回明文 token + 用户 + 时区,客户端存 token 即可。
// EN: login/register response — plaintext token shown once, plus profile and
// timezone to bootstrap with.
@Serializable
data class AuthResultDto(
    val token: String = "",
    val timezone: String = "",
    val user: MeUserDto = MeUserDto(),
)

// 创建/更新任务的请求体:只有提供的字段会生效。
// EN: create/update body — only provided fields take effect.
@Serializable
data class TaskForm(
    val content: String? = null,
    @SerialName("remind_at") val remindAt: String? = null, // RFC3339 UTC;循环任务必须带基准时间
    val cron: String? = null,               // 5 字段 cron,空 = 一次性
    @SerialName("clear_remind") val clearRemind: Boolean? = null,
)

// 关联渠道:哪些平台登录能到达这一个账号。
// EN: a linked channel — which platform logins reach this one account.
@Serializable
data class IdentityDto(
    val id: Long = 0,
    val platform: String = "",
    val label: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class IdentitiesDto(val identities: List<IdentityDto> = emptyList())

// 关联码:App 生成,用户在聊天平台用 /link <code> 兑换。
@Serializable
data class LinkCodeDto(
    val code: String = "",
    @SerialName("expires_at") val expiresAt: String = "",
    @SerialName("ttl_minutes") val ttlMinutes: Int = 10,
    // 现成的 t.me 深链;服务端未配置 Telegram 或取不到 bot 用户名时为空。
    // EN: ready-made t.me deep link; empty when Telegram isn't configured or the
    // bot username couldn't be resolved.
    @SerialName("link_url") val linkUrl: String = "",
    // 真正能接收这个码的平台。服务端给出,而不是客户端写死 "Telegram" —— 写死会在 Discord 也配置好
    // 时藏起一条可用渠道,而在它没配置时又把用户指向一个不存在的地方。
    // EN: the platforms that can actually receive this code, from the server rather than a hardcoded
    // "Telegram" — hardcoding hides a working channel when Discord is also configured, and points at
    // a missing one when it is not.
    val platforms: List<String> = emptyList(),
)

@Serializable
data class PushRegisterDto(
    @SerialName("fcm_token") val fcmToken: String,
    @SerialName("device_name") val deviceName: String,
)

// 服务端错误体:{"error": "..."}
@Serializable
data class ApiErrorDto(val error: String = "")
