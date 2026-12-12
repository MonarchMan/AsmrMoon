package dev.asmrmoon.data.cache

import dev.asmrmoon.ui.components.gridColumns
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ResourcePolicyTest {
    @Test fun directoryPolicy() {
        assertEquals(DAY, directoryLifetime("/", ""))
        assertEquals(360 * MINUTE, directoryLifetime("/中文音声", ""))
        assertEquals(30 * MINUTE, directoryLifetime("/中文音声/作者", ""))
        assertEquals(10 * MINUTE, directoryLifetime("/", "作者"))
    }
    @Test fun expiryAndClockRollback() {
        val t = Timed("x", 10)
        assertTrue(t.fresh(5, 14))
        assertFalse(t.fresh(5, 15))
        assertFalse(t.fresh(5, 8))
    }
    @Test fun evictsLeastRecentlyRead() {
        val cache = MemoryCache<Int, String>(2)
        cache.put(1, Timed("one"))
        cache.put(2, Timed("two"))
        cache.get(1)
        cache.put(3, Timed("three"))
        assertNull(cache.get(2))
        assertEquals("one", cache.get(1)?.value)
        cache.clear()
        assertNull(cache.get(3))
    }
    /** 同一资源的并行打开只加载一次，清理操作后迟到的结果仍可交付原调用方。 */
    @Test fun sharesConcurrentLoadsAndDiscardsLateWrites() = runBlocking {
        val cache = MemoryCache<String, Int>(4)
        val release = CompletableDeferred<Unit>()
        var requests = 0
        suspend fun load() = cache.load("media", DAY, false) {
            requests++
            release.await()
            requests
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { load() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { load() }
        release.complete(Unit)
        assertEquals(1, first.await())
        assertEquals(1, second.await())
        val refresh = CompletableDeferred<Int>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { cache.load("media", DAY, true) { refresh.await() } }
        cache.clear()
        refresh.complete(2)
        assertEquals(2, pending.await())
        assertNull(cache.get("media"))
        assertEquals(3, cache.load("media", DAY, false) { 3 })
    }

    @Test fun weightBudgetPreservesHotEntriesAndSkipsOversizedSnapshots() {
        val cache = MemoryCache<String, Int>(3, budget = 5) { it }
        cache.put("one", Timed(1))
        cache.put("two", Timed(2))
        cache.get("one")
        cache.put("three", Timed(3))
        assertNull(cache.get("two"))
        cache.put("three", Timed(6))
        assertNull(cache.get("three"))
        assertEquals(1, cache.get("one")?.value)
        cache.put("four", Timed(4))
        assertEquals(1, cache.get("one")?.value)
    }

    /** 所有筛选使用同一套宽度计算，测试机为 1440 px、560 dpi。 */
    @Test fun gridWidths() {
        assertEquals(4, gridColumns(360 - 32))
        assertEquals(4, gridColumns(1440 * 160 / 560 - 32))
        assertEquals(3, gridColumns(320 - 32))
        assertEquals(8, gridColumns(760 - 32))
    }
    @Test fun playlistRelativeResource() {
        val base = "https://video.example/one/index.m3u8".toHttpUrl()
        assertEquals("https://video.example/one/a.ts", firstHlsResource(base, "#EXTM3U\n#EXTINF:4\na.ts")?.toString())
        assertNull(firstHlsResource(base, "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128\na.ts"))
        assertNull(firstHlsResource(base, "#EXTM3U\nhttp://video.example/a.ts"))
        assertNull(firstHlsResource(base, "not a playlist"))
    }
}
