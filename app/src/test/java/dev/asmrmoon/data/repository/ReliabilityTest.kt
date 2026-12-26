package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.VideoRevisions
import dev.asmrmoon.data.local.*
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.playback.OpenedSources
import dev.asmrmoon.playback.sameConstraints
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 覆盖异常退出、同名更新、播放来源切换及持久化坏记录，测试数据均位于临时目录。 */
class ReliabilityTest {
    @get:Rule val home = TemporaryFolder()

    @Test fun journalSurvivesRestartAndRejectsTruncatedOrMisplacedRecords() {
        val old = Offline("/a/a.mp4", "content://test/1", "a.mp4", 5, 6, "a", "")
        val next = old.copy(uri = "content://test/2", size = 9, sourceSize = 9, sourceModified = 10)
        val record = Publication("first", next, old)
        val journal = PublicationJournal(home.root)
        journal.prepare(record)
        val marker = journal.entries().single()
        assertEquals(record, PublicationJournal(home.root).read(marker))
        val wrong = marker.copyTo(journal.marker("second", next.path))
        assertNull(journal.read(wrong))
        marker.writeBytes(marker.readBytes().dropLast(1).toByteArray())
        assertNull(journal.read(marker))
    }

    @Test fun versionChangesInvalidateCachedFramesAndAspectAcrossRestarts() {
        val file = home.newFile()
        val versions = VideoRevisions(file)
        val video = MediaEntry("/v.mp4", MediaType.VIDEO, bytes = 100L)
        fun current() = versions.key("one", video.path)
        val unknown = current()
        versions.observe("one", listOf(video))
        val first = current()
        assertNotEquals(unknown, first)
        versions.observe("one", listOf(video.copy(bytes = null)))
        assertEquals(first, current())
        versions.observe("one", listOf(video.copy(bytes = 200)))
        val second = current()
        assertNotEquals(first, second)
        versions.observe("one", listOf(video.copy(bytes = 200, modified = "2025-12-01T00:00:00Z")))
        assertNotEquals(second, current())
        assertNotEquals(current(), versions.key("two", video.path))
        assertEquals(current(), VideoRevisions(file).key("one", video.path))
        versions.clear()
        assertEquals(unknown, current())
    }

    @Test fun sharedBandwidthCountsConcurrentSegmentsAndDropsIdleDebt() {
        val budget = PlaybackBandwidth()
        assertEquals(125L, budget.reserve(65536, 0))
        assertEquals(250L, budget.reserve(65536, 0))
        assertEquals(125L, budget.reserve(65536, 1_000_000_000))
    }

    @Test fun queueReusesOnlyCompatibleLocalSources() {
        val paths = listOf("/a.mp3", "/b.mp3")
        val sources = OpenedSources()
        sources.opened(paths[0], null)
        sources.opened(paths[1], "content://test/2")
        assertTrue(sources.unchanged(paths[0], null))
        assertTrue(sources.unchanged(paths[1], "content://test/2"))
        assertFalse(sources.unchanged(paths[1], "content://test/3"))
        assertFalse(sources.unchanged(paths[1], null))
        assertEquals(mapOf(paths[0] to false, paths[1] to true), sources.local.value)
        sources.invalidate(paths[1])
        assertFalse(sources.local.value.containsKey(paths[1]))
        sources.opened(paths[1], null)
        assertEquals(false, sources.local.value[paths[1]])
        sources.invalidate()
        assertTrue(sources.local.value.isEmpty())
        assertTrue(sameConstraints(paths, paths.toSet(), true))
        assertFalse(sameConstraints(paths, paths.toSet(), false))
        assertFalse(sameConstraints(paths, setOf(paths.first()), true))
    }

    @Test fun malformedQueueSkipsBadElementsWithoutChangingOrder() {
        val saved = storedStrings("""[1,null,"/a.mp3",{},"/../a.mp3","/b.mp4","/a.mp3","file:///c.mp3"]""")
        assertEquals(listOf("/a.mp3", "/b.mp4"), saved!!.mediaPaths())
        assertNull(storedStrings("""["/a.mp3","""))
        assertNull(storedStrings("{}"))
    }
}
