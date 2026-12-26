package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.newDeviceId
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.nextMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueTest {
    /** 冷启动先恢复稳定标识，文件名相同的不同来源互不合并。 */
    @Test fun mixedQueueRestoresOrderBeforeTheIndexIsReady() {
        val device = MediaEntry(newDeviceId(), MediaType.VIDEO, device = DeviceMetadata("同名.mp4"))
        val site = MediaEntry("/目录/同名.mp4", MediaType.VIDEO)
        val other = device.copy(path = newDeviceId())
        val expected = listOf(device.path, site.path, other.path)
        val queue = queuePaths(listOf(device, site, device, other, site.copy(path = newDeviceId(), unavailable = true)))
        assertEquals(expected, queue)
        val saved = listOf(null, device.path, site.path, "content://private/document/1", "local:1",
            device.path, PREVIEW_ID, other.path, device.path + "/a.mp3")
        assertEquals(expected, saved.mediaPaths())
        assertEquals(expected, orderedPaths(expected, randomized(queue, other.path)))
    }

    /** 同一批设备文件不要求站点离线标志，站点下载项仍不可被在线播放请求借用。 */
    @Test fun deviceTracksDoNotChangeSiteConstraints() {
        val device = newDeviceId()
        val site = "/a.mp3"
        val mixed = listOf(device, site)
        assertTrue(sameConstraints(mixed, emptySet(), false))
        assertTrue(sameConstraints(mixed, setOf(site), true))
        assertTrue(sameConstraints(listOf(device), emptySet(), true))
        assertFalse(sameConstraints(mixed, emptySet(), true))
        assertFalse(sameConstraints(mixed, setOf(site), false))
    }

    @Test fun modeCyclesOnceThroughEachSetting() {
        val modes = generateSequence(Mode.ORDER) { it.nextMode() }.take(4).toList()
        assertEquals(listOf(Mode.ORDER, Mode.ONE, Mode.RANDOM, Mode.ORDER), modes)
    }

    @Test fun defaultOrderWrapsWithoutChangingRepeatOneOrShuffle() {
        assertEquals(Player.REPEAT_MODE_ALL, Mode.ORDER.mediaRepeatMode)
        assertEquals(Player.REPEAT_MODE_ONE, Mode.ONE.mediaRepeatMode)
        assertEquals(Player.REPEAT_MODE_OFF, Mode.RANDOM.mediaRepeatMode)
    }

    @Test fun queueKeepsDisplayedOrderWithoutDuplicatePathsOrFolders() {
        val entries = listOf(
            MediaEntry("/A/02.mp3", MediaType.AUDIO), MediaEntry("/A/子目录", MediaType.FOLDER),
            MediaEntry("/A/01.m3u8", MediaType.HLS), MediaEntry("/B/02.mp3", MediaType.AUDIO),
            MediaEntry("/A/02.mp3", MediaType.AUDIO), MediaEntry("/B/试 听.mp4", MediaType.VIDEO),
        )
        assertEquals(listOf("/A/02.mp3", "/A/01.m3u8", "/B/02.mp3", "/B/试 听.mp4"), queuePaths(entries))
    }

    @Test fun onlyCompletedTracksRestartFromZero() {
        assertEquals(7200123L, savedPosition(7200123, false))
        assertEquals(0L, savedPosition(7200123, true))
        assertEquals(0L, savedPosition(-1, false))
    }

    @Test fun elapsedTimeDeadlineCannotBecomeNegative() {
        val timer = SleepTimer.Deadline(61000)
        assertEquals(60000L, timer.remaining(1000))
        assertEquals(0L, timer.remaining(61000))
        assertEquals(0L, timer.remaining(71000))
    }
}
