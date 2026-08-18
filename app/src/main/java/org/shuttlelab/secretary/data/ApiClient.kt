package org.shuttlelab.secretary.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

// 服务端返回的错误(HTTP 状态 + {"error": "..."})。
class ApiException(val code: Int, message: String) : IOException(message)

/**
 * 极简 REST 客户端:单例 OkHttp + 手写 JSON 编解码(kotlinx-serialization)。
 * 不引 Retrofit —— 项目风格与 SMSForwarder 一致,依赖越少越好。
 *
 * 请求体由调用方用 [Json.encodeToString] 在编译期解析(如 mapOf(...)),
 * 避免运行期对 Map 等类型查不到 serializer;响应体按 DTO 类型在运行期解析。
 *
 * EN: minimal REST client: one OkHttpClient + hand-rolled JSON
 * (kotlinx-serialization). No Retrofit — same lean-dependency style as
 * SMSForwarder. Request bodies are encoded at the call site (compile-time
 * serializer, works for maps); responses decode by DTO type at runtime.
 */
class ApiClient(
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    /**
     * 读超时必须**大于**服务端的处理上限,而不是小于。
     *
     * 之前是 100 秒,注释写着"服务端超时 2 分钟,这里给 100 秒,留出网络余量" —— **余量加反了**。
     * 服务端 `/chat` 给自己 120 秒(`chatHandlerCap`),所以任何耗时 100–120 秒的对话(多轮工具调用
     * 完全可能达到)会:客户端在 100 秒放弃并显示报错,而服务端在 120 秒内**成功建好了任务**。
     * 用户看到失败、重试,于是得到**重复的任务**。
     *
     * 这与服务端那个"轮次用尽即报错"的缺陷是同一个形状:一次成功的写入被报告成失败,而唯一能察觉的人
     * 是用户,他察觉的方式是发现自己有了两条一样的待办。等待的那一方必须给得更长 —— 余量属于它。
     *
     * 150 秒 = 服务端上限 120 秒 + 30 秒网络余量。OkHttp 的 readTimeout 是"两次读之间的空闲上限",
     * 而服务端在回复就绪之前什么都不发,所以这个值实际上就是整轮的等待上限。**不要设 callTimeout**,
     * 那会给整次调用加一个更硬的上限,把同一个问题带回来。
     *
     * EN: the read timeout must be LONGER than the server's own cap, not shorter. It was 100s,
     * justified as "the server times out at 2min, so the client allows 100s, leaving network margin" —
     * the margin was on the wrong side. The server's /chat gives itself 120s (chatHandlerCap), so any
     * turn taking 100–120s — reachable with several tool rounds — has the client give up at 100s and
     * show an error while the server finishes and HAS created the tasks. The user sees a failure,
     * retries, and ends up with duplicates.
     *
     * Same shape as the server-side defect where exhausting the tool-round budget returned an error
     * after the tasks had been created: a successful write reported as a failure, noticed only by the
     * user, and only by finding two identical todos. The side that WAITS is the side that needs the
     * margin.
     *
     * 150s = the server's 120s cap + 30s of network margin. OkHttp's readTimeout bounds the idle gap
     * between reads, and the server sends nothing until the reply is ready, so it is effectively the
     * whole-turn budget. Do NOT add callTimeout — that imposes a harder ceiling on the entire call and
     * reintroduces the same problem.
     */
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private suspend fun <T : Any> call(
        baseUrl: String,
        apiKey: String,
        method: String,
        path: String,
        bodyJson: String?,
        responseType: kotlin.reflect.KClass<T>,
    ): T = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, path)
        val reqBuilder = Request.Builder().url(url)
        // 空 key = 公开端点(auth/register、auth/login),不带头。
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (bodyJson != null) {
            reqBuilder.method(method, bodyJson.toRequestBody(jsonMedia))
        } else if (method == "POST" || method == "PUT" || method == "PATCH") {
            // OkHttp 要求 POST/PUT/PATCH 必须带请求体,否则抛异常被当成网络错误。
            // EN: OkHttp requires a body for POST/PUT/PATCH — empty body for
            // body-less calls (clear chat, logout, complete).
            reqBuilder.method(method, "".toRequestBody(jsonMedia))
        } else {
            reqBuilder.method(method, null)
        }
        http.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val err = runCatching { json.decodeFromString(ApiErrorDto.serializer(), text).error }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}"
                throw ApiException(resp.code, err)
            }
            @Suppress("UNCHECKED_CAST")
            val kser = serializer(responseType.java) as KSerializer<T>
            json.decodeFromString(kser, text)
        }
    }

    private fun buildUrl(baseUrl: String, path: String): String {
        val b = baseUrl.trimEnd('/')
        val p = if (path.startsWith("/")) path else "/$path"
        return b + "/api/v1" + p
    }

    // --- 业务方法(全部 suspend,返回类型与服务端 wire shape 对应) ---

    /** 注册新 App 账号并返回设备 key。 */
    suspend fun register(baseUrl: String, username: String, password: String, deviceName: String, timezone: String = "", replaceKey: String = ""): AuthResultDto =
        call(baseUrl, "", "POST", "/auth/register",
            json.encodeToString(AuthRequestDto(username, password, deviceName, timezone, replaceKey)), AuthResultDto::class)

    /** 登录并返回新的设备 key。 */
    suspend fun login(baseUrl: String, username: String, password: String, deviceName: String, timezone: String = "", replaceKey: String = ""): AuthResultDto =
        call(baseUrl, "", "POST", "/auth/login",
            json.encodeToString(AuthRequestDto(username, password, deviceName, timezone, replaceKey)), AuthResultDto::class)

    /**
     * 删除账号及其全部数据(不可恢复)。请求体带用户名做二次确认。
     * EN: delete the account and everything in it, irreversibly. The username in
     * the body is the confirmation.
     */
    suspend fun deleteAccount(baseUrl: String, apiKey: String, username: String): OkDto =
        call(baseUrl, apiKey, "DELETE", "/me",
            json.encodeToString(mapOf("username" to username)), OkDto::class)

    /** 生成关联码,用户在 Telegram 里用 /link <code> 兑换。 */
    suspend fun createLinkCode(baseUrl: String, apiKey: String): LinkCodeDto =
        call(baseUrl, apiKey, "POST", "/me/link-code", null, LinkCodeDto::class)

    /** 列出能到达本账号的所有渠道。 */
    suspend fun listIdentities(baseUrl: String, apiKey: String): IdentitiesDto =
        call(baseUrl, apiKey, "GET", "/me/identities", null, IdentitiesDto::class)

    /** 解除某个渠道的关联(服务端拒绝解除最后一个)。 */
    suspend fun deleteIdentity(baseUrl: String, apiKey: String, id: Long): OkDto =
        call(baseUrl, apiKey, "DELETE", "/me/identities/$id", null, OkDto::class)

    /**
     * 修改密码。需要旧密码 —— 设备 key 只证明"这台设备登录过",旧密码才证明"这个人知道那个秘密"。
     * EN: change the password. The old one is required: a device key only proves this device was
     * logged in, while the old password proves the person knows the secret being replaced.
     */
    suspend fun changePassword(baseUrl: String, apiKey: String, oldPassword: String, newPassword: String): OkDto =
        call(baseUrl, apiKey, "POST", "/auth/password",
            json.encodeToString(mapOf("old_password" to oldPassword, "new_password" to newPassword)),
            OkDto::class)

    /**
     * 申请把重置码发到已关联的聊天渠道。**无需登录**(用户正是登不进来才用它)。
     * 服务端对"账号不存在"和"没有可投递渠道"回同一句话,所以这里也不该假装能区分。
     * EN: ask for a reset code on a linked chat channel. No credential needed — being unable to log
     * in is the reason for using it. The server answers identically for "no such account" and "no
     * deliverable channel", so this must not pretend to tell them apart either.
     */
    suspend fun requestPasswordReset(baseUrl: String, username: String): ResetRequestDto =
        call(baseUrl, "", "POST", "/auth/reset/request",
            json.encodeToString(mapOf("username" to username)), ResetRequestDto::class)

    /** 用重置码设置新密码。 */
    suspend fun confirmPasswordReset(baseUrl: String, username: String, code: String, newPassword: String): OkDto =
        call(baseUrl, "", "POST", "/auth/reset/confirm",
            json.encodeToString(
                mapOf("username" to username, "code" to code, "new_password" to newPassword),
            ), OkDto::class)

    /** 退出登录:撤销当前设备 key。 */
    suspend fun logout(baseUrl: String, apiKey: String): OkDto =
        call(baseUrl, apiKey, "POST", "/auth/logout", null, OkDto::class)

    suspend fun me(baseUrl: String, apiKey: String): MeDto =
        call(baseUrl, apiKey, "GET", "/me", null, MeDto::class)

    /** 更新账号时区(IANA 名)。返回体带回生效的时区。 */
    suspend fun setTimezone(baseUrl: String, apiKey: String, tz: String): OkDto =
        call(baseUrl, apiKey, "POST", "/me/tz",
            json.encodeToString(mapOf("timezone" to tz)), OkDto::class)

    suspend fun listTasks(baseUrl: String, apiKey: String, status: String, limit: Int = 50, offset: Int = 0): TaskListDto =
        call(baseUrl, apiKey, "GET", "/tasks?status=$status&limit=$limit&offset=$offset", null, TaskListDto::class)

    suspend fun createTask(baseUrl: String, apiKey: String, form: TaskForm): TaskDto =
        call(baseUrl, apiKey, "POST", "/tasks", json.encodeToString(form), TaskDto::class)

    suspend fun updateTask(baseUrl: String, apiKey: String, id: Long, form: TaskForm): TaskDto =
        call(baseUrl, apiKey, "PATCH", "/tasks/$id", json.encodeToString(form), TaskDto::class)

    suspend fun deleteTask(baseUrl: String, apiKey: String, id: Long): OkDto =
        call(baseUrl, apiKey, "DELETE", "/tasks/$id", null, OkDto::class)

    /**
     * 清空全部已完成任务。走批量端点而不是逐条删:一年的归档是几百行,拆成几百个请求
     * 中途失败会留下"清了一半"的列表。
     * EN: clear the whole Done archive. A bulk endpoint rather than deleting one by one: a
     * year of archive is hundreds of rows, and as individual requests a failure halfway
     * leaves a partly cleared list.
     */
    suspend fun deleteCompletedTasks(baseUrl: String, apiKey: String): DeletedDto =
        call(baseUrl, apiKey, "DELETE", "/tasks/completed", null, DeletedDto::class)

    // --- 日志 ---
    // 日志在服务端一直存在(agent 的 log_task 会写它,admin 后台能读它),但**从来没有 HTTP 端点**,
    // 所以 App 既看不到也改不了 —— 这就是登录页写着"你的待办、提醒、日志助手"而 App 里根本没有日志
    // 界面的原因。这几个方法接的是刚补上的那组端点。
    // EN: the journal has always existed server-side (the agent's log_task writes it, the admin
    // console reads it) but had NO HTTP endpoint, so the app could neither show nor edit it — which is
    // why the login screen advertised "your todo, reminder & journal assistant" over a product with no
    // journal surface. These methods talk to the endpoints that were just added.
    suspend fun listJournal(baseUrl: String, apiKey: String, limit: Int = 50, offset: Int = 0): JournalListDto =
        call(baseUrl, apiKey, "GET", "/journal?limit=$limit&offset=$offset", null, JournalListDto::class)

    suspend fun createJournal(baseUrl: String, apiKey: String, form: JournalForm): JournalDto =
        call(baseUrl, apiKey, "POST", "/journal", json.encodeToString(form), JournalDto::class)

    suspend fun updateJournal(baseUrl: String, apiKey: String, id: Long, form: JournalForm): JournalDto =
        call(baseUrl, apiKey, "PATCH", "/journal/$id", json.encodeToString(form), JournalDto::class)

    suspend fun deleteJournal(baseUrl: String, apiKey: String, id: Long): OkDto =
        call(baseUrl, apiKey, "DELETE", "/journal/$id", null, OkDto::class)

    suspend fun completeTask(baseUrl: String, apiKey: String, id: Long): CompleteDto =
        call(baseUrl, apiKey, "POST", "/tasks/$id/complete", null, CompleteDto::class)

    /**
     * 把已完成的任务改回未完成,并恢复提醒时间(「完成」的撤销)。
     * remindAtUtc 由调用方给出 —— 服务端在完成时清掉了它,行本身已经不知道原本何时到期。
     * EN: reopen a completed task, restoring its reminder (the Undo for "done").
     * remindAtUtc comes from the caller: completing cleared it server-side, so the row
     * no longer knows when it was due.
     */
    suspend fun reopenTask(baseUrl: String, apiKey: String, id: Long, remindAtUtc: String): OkDto =
        call(baseUrl, apiKey, "POST", "/tasks/$id/reopen",
            json.encodeToString(mapOf("remind_at" to remindAtUtc)), OkDto::class)

    /** 取单条任务(通知深链打开编辑页时用)。 */
    suspend fun getTask(baseUrl: String, apiKey: String, id: Long): TaskDto =
        call(baseUrl, apiKey, "GET", "/tasks/$id", null, TaskDto::class)

    /** 推迟提醒到 remindAt(RFC3339 UTC);通知上的「稍后提醒」调用。 */
    suspend fun snoozeTask(baseUrl: String, apiKey: String, id: Long, remindAtUtc: String): OkDto =
        call(baseUrl, apiKey, "POST", "/tasks/$id/snooze",
            json.encodeToString(mapOf("remind_at" to remindAtUtc)), OkDto::class)

    suspend fun listMessages(baseUrl: String, apiKey: String, limit: Int = 50, offset: Int = 0): MessagesDto =
        call(baseUrl, apiKey, "GET", "/messages?limit=$limit&offset=$offset", null, MessagesDto::class)

    /** 清空当前账号的全部聊天历史(服务端永久删除)。 */
    suspend fun clearMessages(baseUrl: String, apiKey: String): OkDto =
        call(baseUrl, apiKey, "POST", "/messages/clear", null, OkDto::class)

    suspend fun chat(baseUrl: String, apiKey: String, text: String): ChatDto =
        call(baseUrl, apiKey, "POST", "/chat", json.encodeToString(mapOf("text" to text)), ChatDto::class)

    /**
     * 上报"这条提醒已在本地提醒过用户",让服务端丢弃排队中的兜底推送。
     * 不 ack 的话推送会在几秒后到达,并因共用通知栏 tag 替换掉本地那条通知、再响一遍。
     * EN: report that this reminder was already delivered locally so the server
     * drops the queued fallback push — otherwise it lands seconds later and, on
     * the shared shade tag, replaces the local notification and chimes again.
     */
    suspend fun ackPush(baseUrl: String, apiKey: String, msgId: String): OkDto =
        call(baseUrl, apiKey, "POST", "/push/ack",
            json.encodeToString(mapOf("msg_id" to msgId)), OkDto::class)

    /** 让服务端立刻给本账号的设备发一条测试推送(端到端验证推送链路)。 */
    suspend fun testPush(baseUrl: String, apiKey: String): OkDto =
        call(baseUrl, apiKey, "POST", "/push/test", null, OkDto::class)

    suspend fun registerPush(baseUrl: String, apiKey: String, fcmToken: String, deviceName: String): OkDto =
        call(baseUrl, apiKey, "POST", "/push/register",
            json.encodeToString(PushRegisterDto(fcmToken, deviceName)), OkDto::class)
}
