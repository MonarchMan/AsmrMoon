package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.mediaBlockKey
import dev.asmrmoon.data.local.entity.SeenFile
import dev.asmrmoon.data.local.entity.Subscription
import org.junit.Assert.*
import org.junit.Test

/** 订阅记录和实际下载索引相互独立，取消或删除并不触发下一轮补下。 */
class SubscriptionsTest {
    private val rule = Subscription("r", null, "/author", batch = 1)
    private fun file(name: String, time: Long = 2L, size: Long = 10L) = SeenFile("r", "/author/$name", size, time)

    @Test fun initialSnapshotIncludesNestedMediaOnly() {
        val files = listOf(file("a.mp3"), file("disc/b.mp4"), file("c.m3u8"))
        val plan = planScan(rule, emptyList(), files + file("notes.txt") + files.first().copy(path = "/author2/z.mp3"))
        assertEquals(files, plan.observed)
        assertTrue(plan.selected.isEmpty())
        assertTrue(planScan(rule.copy(initialized = true), plan.observed, files).selected.isEmpty())
    }

    @Test fun batchesDoNotLoseUnclaimedFiles() {
        val include = rule.copy(initialized = true, filter = "video")
        val files = listOf(file("a.m3u8"), file("c.mp3", 5), file("b.mp4", 4))
        val first = planScan(include, emptyList(), files)
        assertEquals(listOf(files.last()), first.selected)
        assertEquals(1, first.left)
        assertFalse(files.first() in first.observed)
        val next = planScan(include, first.observed, files)
        assertEquals(listOf(files.first()), next.selected)
        assertEquals(0, next.left)
    }

    @Test fun updateAndMissingMetadata() {
        val old = file("a.mp3")
        val scan = rule.copy(initialized = true)
        for (replacement in listOf(old.copy(size = 99), old.copy(modified = 9)))
            assertEquals(listOf(replacement), planScan(scan, listOf(old), listOf(replacement)).selected)
        val unknown = old.copy(size = null, modified = null)
        val plan = planScan(scan, listOf(old), listOf(unknown))
        assertTrue(plan.observed.isEmpty())
        assertTrue(plan.selected.isEmpty())
    }

    @Test fun accountAndVersionSeparateCache() {
        val source = SourceInfo(10, 50)
        val path = "/author/work.mp3"
        val key = mediaBlockKey(null, path, source)
        assertNotNull(key)
        assertNotEquals(key, mediaBlockKey("guest", path, source))
        assertNotEquals(key, mediaBlockKey(null, path, source.copy(modified = 51)))
        assertNotEquals(key, mediaBlockKey(null, path, source.copy(size = 11)))
        assertNull(mediaBlockKey(null, path, source.copy(modified = null)))
        assertNull(mediaBlockKey("已保存的账号", path, source))
        assertNull(mediaBlockKey(null, "/author/list.m3u8", source))
    }
}
