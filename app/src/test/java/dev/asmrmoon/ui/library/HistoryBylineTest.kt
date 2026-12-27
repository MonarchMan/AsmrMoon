package dev.asmrmoon.ui.library

import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import dev.asmrmoon.util.clock
import org.junit.Assert.*
import org.junit.Test

/** 播放历史在子目录、本机媒体、已失效作品之间切换时不得混用署名和跳转目标。 */
class HistoryBylineTest {
    private val site = MediaEntry("/中文/山间/雨声/第一集.mp3", MediaType.AUDIO)
    private val device = MediaEntry(newDeviceId(), MediaType.VIDEO,
        device = DeviceMetadata("rain.mp4", artist = " 山间 "))

    @Test fun nestedSiteTrackKeepsAuthorAndFullProgress() {
        val position = 3_690_000L
        val line = historyByline(site, position)
        assertEquals("山间", line.name)
        assertEquals(MediaEntry("/中文/山间", MediaType.FOLDER), line.author)
        assertEquals("已听 " + clock(position), line.progress)
        assertNull(historyByline(site.copy(unavailable = true), position).author)
    }

    @Test fun noProgressKeepsOnlyTheRealCreator() {
        assertEquals("山间", historyByline(site, 0).name)
        assertNull(historyByline(site, 0).progress)
        assertEquals(HistoryByline("山间", null, null), historyByline(device, -1))
        val unnamed = device.copy(device = DeviceMetadata("rain.mp4", artist = "   "))
        assertEquals(HistoryByline(null, null, null), historyByline(unnamed, 0))
    }

    @Test fun missingAuthorKeepsProgressWithoutInventingArtistOrDirectory() {
        val direct = MediaEntry("/中文/第一集.mp3", MediaType.AUDIO)
        val missing = device.copy(device = null, unavailable = true)
        for (item in listOf(direct, missing)) {
            assertEquals(HistoryByline(null, null, "已听 " + clock(30_000)), historyByline(item, 30_000))
        }
    }
}
