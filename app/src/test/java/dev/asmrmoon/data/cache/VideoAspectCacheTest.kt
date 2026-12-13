package dev.asmrmoon.data.cache

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 用独立临时目录模拟冷启动，验证方向、来源优先级和会话隔离。 */
class VideoAspectCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "index")
    private val key = aspectKey("guest", "/sample.mp4")

    @Test fun rotatesOnlyEncodedDimensions() {
        for (angle in listOf(90, 270, -90)) assertEquals(9f / 16, metadataAspect(1920, 1080, angle))
        for (angle in listOf(0, 180)) assertEquals(16f / 9, metadataAspect(1920, 1080, angle))
        assertEquals(1f, metadataAspect(720, 720, 90))
        assertNull(metadataAspect(0, 1080, 0))
        assertNull(metadataAspect(1920, -1, 90))
        assertNull(metadataAspect(1920, 1080, 45))
    }

    @Test fun realPlaybackSurvivesRestartAndLateThumbnail() {
        val cache = VideoAspectCache(file)
        cache.put(key, 16f / 9, false)
        assertEquals(16f / 9, VideoAspectCache(file).get(key))
        cache.put(key, 9f / 16, true)
        val cold = VideoAspectCache(file)
        cold.put(key, 16f / 9, false)
        assertEquals(9f / 16, cold.get(key))
        cold.put(key, 1f, true)
        assertEquals(1f, VideoAspectCache(file).get(key))
    }

    @Test fun separatesSessionsAndItemsAndClearsDisk() {
        val cache = VideoAspectCache(file)
        cache.put(key, 1f, false)
        assertNull(cache.get(aspectKey("other", "/sample.mp4")))
        assertNull(cache.get(aspectKey("guest", "/another.mp4")))
        assertFalse(file.readBytes().decodeToString().contains("/sample.mp4"))
        cache.clear()
        assertEquals(0L, cache.bytes())
        assertNull(cache.get(key))
        assertNull(VideoAspectCache(file).get(key))
    }

    @Test fun expiredCorruptAndInvalidRecordsAreMisses() {
        file.writeBytes(byteArrayOf(0, 0, 0, 1, 0))
        val cache = VideoAspectCache(file)
        assertNull(cache.get(key))
        cache.put(key, 1f, true, DAY)
        for (bad in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) cache.put(key, bad, true, DAY)
        assertEquals(1f, cache.get(key, DAY))
        assertNull(cache.get(key, DAY - 1))
        assertNull(cache.get(key, 31 * DAY))
        cache.put(key, .5f, false, 31 * DAY)
        assertEquals(.5f, cache.get(key, 31 * DAY))
    }
}
