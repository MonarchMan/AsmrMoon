package dev.asmrmoon.playback

import org.junit.Assert.*
import org.junit.Test

/** 倒计时、切歌、暂停和拖动使用同一份会话音量基线。 */
class SleepFadeTest {
    @Test fun customDurationHasBounds() {
        assertEquals(1, sleepMinutes("1"))
        assertEquals(1440, sleepMinutes("1440"))
        listOf("", "0", "1441", "99999999999", "1.5", "-5", "+1", "１").forEach { assertNull(sleepMinutes(it)) }
    }

    @Test fun deadlineIsIndependentOfSpeedAndNeverCompounds() {
        val fade = SleepFade()
        val timer = SleepTimer.Deadline(60_000L)
        assertNull(fade.volume(timer, 30_000L, -1L, 0L, 2f, .8f))
        assertEquals(.4f, fade.volume(timer, 45_000L, -1L, 0L, 2f, .8f)!!, .0001f)
        assertEquals(.2f, fade.volume(timer, 52_500L, -1L, 0L, .5f, .4f)!!, .0001f)
        assertEquals(0f, fade.volume(timer, 60_001L, -1L, 0L, 1f, .2f)!!, .0001f)
        assertEquals(.8f, fade.restore())
        assertNull(fade.restore())
    }

    @Test fun endOfTrackRespondsToSpeedSeekingAndUnknownDuration() {
        val fade = SleepFade()
        val timer = SleepTimer.EndOfTrack
        assertEquals(.5f, fade.volume(timer, 0L, 90_000L, 60_000L, 2f, 1f))
        assertEquals(1f, fade.volume(timer, 0L, 90_000L, 0L, 2f, .5f))
        assertFalse(fade.active)
        assertEquals(.5f, fade.volume(timer, 0L, 90_000L, 82_500L, .5f, 1f))
        assertEquals(1f, fade.volume(timer, 0L, -1L, 0L, 1f, .5f))
        assertNull(fade.volume(timer, 0L, 0L, 0L, 1f, 1f))
    }

    @Test fun pauseAndCancelRestoreOnceIncludingMutedSessions() {
        val fade = SleepFade()
        val timer = SleepTimer.Deadline(15_000L)
        assertEquals(.25f, fade.volume(timer, 0L, 0L, 0L, 1f, .5f))
        assertEquals(.5f, fade.restore())
        assertNull(fade.restore())
        assertEquals(0f, fade.volume(timer, 0L, 0L, 0L, 1f, 0f))
        assertEquals(0f, fade.volume(SleepTimer.Off, 0L, 0L, 0L, 1f, 0f))
        assertFalse(fade.active)
    }
}
