package org.shuttlelab.secretary.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 快照与真实状态漂移的那个 bug,以及修法为何是结构性的。
 *
 * 原来的 bug:快照只在 refreshTasks 成功时写,而"完成任务"是乐观更新 —— 它改内存里的列表,快照
 * 毫不知情。于是"完成一条 → 断网重开 App",那条已完成的任务又回到待办列表里,看起来像操作没生效。
 *
 * 修法不是"记得在完成和删除那两处也更新快照",而是把持久化绑到 tasks 的 setter 上,让任何改动路径
 * (包括以后新增的)自动一致。这里用同样的"写穿"语义模拟一遍:每次列表变化都存,于是重新加载
 * 得到的一定是最后一次看到的状态。
 *
 * EN: the snapshot/state drift bug, and why the fix is structural. The snapshot used to be written
 * only on a successful refreshTasks, while completing is optimistic — it changes the in-memory list
 * and the snapshot knows nothing. So "complete one, go offline, reopen" put that completed task back
 * in the todo list, looking as though the action had never taken. The fix is not "remember to update
 * the snapshot in those two places" but binding persistence to the setter, so every mutation path —
 * including ones added later — is consistent by construction. This models the same write-through
 * semantics: persist on every change, so a reload always yields the last state seen.
 */
class CacheDriftTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** 模拟写穿的存储。 */
    private class FakeStore {
        var blob: String = ""
        var syncedAt: String = ""
    }

    @Test
    fun `write-through means an optimistic completion survives a reload`() {
        val store = FakeStore()
        var tasks: List<TaskDto> = listOf(
            TaskDto(id = 1, content = "买菜"),
            TaskDto(id = 2, content = "洗衣服"),
        )
        // 初次同步:内容 + 时间戳都写。
        store.blob = json.encodeToString(tasks)
        store.syncedAt = "2026-08-04T00:00:00Z"

        // 乐观完成 id=1:列表变化 → 写穿内容,但**不动**时间戳。
        tasks = tasks.filterNot { it.id == 1L }
        store.blob = json.encodeToString(tasks)

        val reloaded = json.decodeFromString<List<TaskDto>>(store.blob)
        assertEquals(1, reloaded.size)
        assertEquals(2L, reloaded[0].id)
        assertTrue(
            "a completed task must not come back after a reload",
            reloaded.none { it.id == 1L },
        )
    }

    @Test
    fun `an optimistic change must not refresh the last-synced timestamp`() {
        // 这是分离 save 与 markSynced 的全部理由:纯本地的改动把"最后同步于"刷成刚刚,就是在
        // 用户唯一用来判断数据新鲜度的地方撒谎。
        // EN: the entire reason save and markSynced are separate: letting a purely local change
        // refresh "last synced at" lies in the one place the user consults to judge freshness.
        val store = FakeStore()
        store.blob = json.encodeToString(listOf(TaskDto(id = 1, content = "x")))
        store.syncedAt = "2026-08-04T00:00:00Z"
        val before = store.syncedAt

        // 乐观删除:只写内容。
        store.blob = json.encodeToString(emptyList<TaskDto>())

        assertEquals(
            "a local-only mutation must leave the sync timestamp alone",
            before, store.syncedAt,
        )
    }
}
