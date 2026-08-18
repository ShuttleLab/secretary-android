package org.shuttlelab.secretary.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 快照的序列化格式测试(不碰 Android,所以能在 JVM 上跑)。
 *
 * 为什么值得测:离线快照是用 App 自己的 DTO 序列化的,而那些 DTO 是照**服务端 wire shape**
 * 定义的、会随服务端演进。一旦新增字段导致老快照解析失败,失败的方式必须是"退回空表"
 * ——那只是少显示一次离线数据;而不能是抛异常,因为解析发生在 ViewModel 构造期间,抛出去
 * 就是**冷启动直接崩**,而且崩在断网这种最没法自救的场景里。
 *
 * EN: the snapshot's serialisation format, testable on the JVM since it touches no Android.
 * Worth testing because the offline snapshot is serialised from the app's own DTOs, which are
 * defined against the SERVER's wire shape and evolve with it. When a new field makes an old
 * snapshot unparseable, the failure has to be "fall back to an empty list" — merely one missed
 * offline render — and must not be an exception, because parsing happens while the ViewModel is
 * being constructed, so throwing means a hard crash on cold start, in the offline situation
 * where the user can do least about it.
 */
class TaskCacheTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a snapshot round-trips through JSON`() {
        val tasks = listOf(
            TaskDto(id = 7, content = "洗衣服", remindNextAt = "2035-06-15T03:00:00Z"),
            TaskDto(id = 8, content = "no reminder", cron = ""),
        )
        val back = json.decodeFromString<List<TaskDto>>(json.encodeToString(tasks))
        assertEquals(tasks, back)
    }

    @Test
    fun `an unknown field does not break an older snapshot`() {
        // 服务端将来加字段时,老客户端读新快照必须照常工作(ignoreUnknownKeys)。
        val raw = """[{"id":1,"content":"x","status":"open","future_field":"whatever"}]"""
        val back = json.decodeFromString<List<TaskDto>>(raw)
        assertEquals(1, back.size)
        assertEquals("x", back[0].content)
    }

    @Test
    fun `corrupt JSON is a recoverable failure, never a throw at the call site`() {
        // TaskCache.load 用 runCatching 包住解析并返回空表;这里验证解析确实会失败,
        // 也就是说那层 runCatching 不是多余的。
        // EN: TaskCache.load wraps parsing in runCatching and returns an empty list; this
        // confirms the parse really does fail, i.e. that the runCatching is not redundant.
        val result = runCatching { json.decodeFromString<List<TaskDto>>("{not json") }
        assertTrue("corrupt input must fail to parse", result.isFailure)
        assertEquals(emptyList<TaskDto>(), result.getOrElse { emptyList() })
    }
}
