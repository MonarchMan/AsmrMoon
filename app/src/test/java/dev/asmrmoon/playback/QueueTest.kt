package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.nextMode
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueTest {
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
