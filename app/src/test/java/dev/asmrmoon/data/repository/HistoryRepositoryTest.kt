package dev.asmrmoon.data.repository

import dev.asmrmoon.model.newDeviceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用既有 JSON 历史和内存写入回调验证资料库、队列的共同顺序，不依赖设备存储。 */
class HistoryRepositoryTest {
    /** 上次的历史首项再次起播，即使没有磁盘改动也要加入本次播放。 */
    @Test fun restoringDoesNotCountAsPlaying() {
        val history = HistoryRepository("""["/a.mp3","/b.mp4","/a.mp3",null]""") {
            error("恢复或续播首项不应回写")
        }
        assertEquals(listOf("/a.mp3", "/b.mp4"), history.recent.value)
        assertTrue(history.sessionRecent.value.isEmpty())
        history.record("/a.mp3")
        history.record("/a.mp3")
        assertEquals(listOf("/a.mp3"), history.sessionRecent.value)
    }

    /** 重播仅改变同一媒体标识的位置。不同目录同名文件和本机文件分别保留。 */
    @Test fun replayMovesTheSameItemToTheFrontOfBothLists() {
        val a = "/甲/听雨.mp3"
        val b = "/乙/听雨.mp3"
        val c = newDeviceId()
        val d = "/d.mp4"
        val history = HistoryRepository("""["/旧.mp3"]""") {}
        listOf(a, b, c, a, d).forEach(history::record)
        val expected = listOf(d, a, c, b)
        assertEquals(expected + "/旧.mp3", history.recent.value)
        assertEquals(expected, history.sessionRecent.value)
    }

    /** 删除当前作品或清空后，播放服务的同曲进度事件不应立刻重建记录。 */
    @Test fun removingAndClearingAlsoRemoveSessionEntries() {
        val history = HistoryRepository(null) {}
        history.record("/a.mp3")
        history.record("/b.mp3")
        history.remove("/b.mp3")
        history.record("/b.mp3")
        assertEquals(listOf("/a.mp3"), history.recent.value)
        assertEquals(history.recent.value, history.sessionRecent.value)
        history.clearRecent()
        history.record("/b.mp3")
        assertTrue(history.recent.value.isEmpty())
        assertTrue(history.sessionRecent.value.isEmpty())
        history.record("/a.mp3")
        history.record("/b.mp3")
        assertEquals(listOf("/b.mp3", "/a.mp3"), history.sessionRecent.value)
    }

    /** 读取、写回与本次标记都受相同上限约束，最早的条目优先淘汰。 */
    @Test fun bothRestoredAndNewHistoryKeepFiveHundredItems() {
        val paths = (1..502).map { "/$it.mp3" }
        val raw = paths.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        var persisted = emptyList<String>()
        val history = HistoryRepository(raw) { persisted = it }
        assertEquals(paths.take(500), history.recent.value)
        paths.forEach(history::record)
        val expected = paths.takeLast(500).reversed()
        assertEquals(expected, persisted)
        assertEquals(expected, history.recent.value)
        assertEquals(expected, history.sessionRecent.value)
    }
}
