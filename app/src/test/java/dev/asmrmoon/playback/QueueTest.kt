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
    /** 移除前后散落的设备文件时保留当前项，不能误删同一请求中出现的站点路径。 */
    @Test fun removingDeviceFilesRetainsOtherSourcesAndCurrentItem() {
        val first = newDeviceId()
        val active = newDeviceId()
        val last = newDeviceId()
        val order = listOf(first, "/下载.wav", active, "/在线.wav", last)
        val kept = remainingQueue(order, active, setOf(first, last, "/下载.wav", "/在线.wav"))
        assertEquals(listOf("/下载.wav", active, "/在线.wav"), kept.paths)
        assertEquals(active, kept.current)
        assertEquals(1, kept.index)
    }

    /** 预览和普通播放都优先选下一条；移除末尾则回到上一条，全空不保留旧位置。 */
    @Test fun removedCurrentSelectsNeighbourOrClearsQueue() {
        val current = newDeviceId()
        val adjacent = newDeviceId()
        val removed = setOf(current, adjacent)
        val order = listOf("/前.wav", current, adjacent, "/后.wav")
        assertEquals("/后.wav", remainingQueue(order, current, removed).current)
        assertEquals("/前.wav", remainingQueue(order.dropLast(1), current, removed).current)
        val empty = remainingQueue(listOf(current, adjacent), current, removed)
        assertTrue(empty.paths.isEmpty())
        assertEquals(-1, empty.index)
        assertEquals(null, empty.current)
    }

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
