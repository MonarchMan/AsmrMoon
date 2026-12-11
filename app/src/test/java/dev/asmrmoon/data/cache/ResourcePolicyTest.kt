package dev.asmrmoon.data.cache

import dev.asmrmoon.ui.components.gridColumns
import okhttp3.HttpUrl.Companion.toHttpUrl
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
    @Test fun gridWidths() {
        assertEquals(4, gridColumns(360 - 32, false))
        assertEquals(4, gridColumns(411 - 32, false))
        assertEquals(3, gridColumns(320 - 32, false))
        assertEquals(2, gridColumns(411 - 32, true))
    }
    @Test fun playlistRelativeResource() {
        val base = "https://video.example/one/index.m3u8".toHttpUrl()
        assertEquals("https://video.example/one/a.ts", firstHlsResource(base, "#EXTM3U\n#EXTINF:4\na.ts")?.toString())
        assertNull(firstHlsResource(base, "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128\na.ts"))
        assertNull(firstHlsResource(base, "#EXTM3U\nhttp://video.example/a.ts"))
        assertNull(firstHlsResource(base, "not a playlist"))
    }
}
