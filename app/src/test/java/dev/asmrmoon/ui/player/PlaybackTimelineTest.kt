package dev.asmrmoon.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证三段轨道的时间边界，不按预读目标推算已下载内容。 */
class PlaybackTimelineTest {
    @Test fun longVideoUsesActualAbsoluteEndpoint() {
        val time = PlaybackTimeline(63_500, 7_200_000, 112_600)
        assertTrue(time.hasBuffer)
        assertEquals(49_100L, time.buffered - time.position)
        assertEquals(112_600f / 7_200_000, time.fraction(time.buffered), 0.000001f)
    }

    @Test fun staleBufferAfterForwardSeekIsNotDisplayed() {
        val time = PlaybackTimeline(180_000, 600_000, 112_600)
        assertFalse(time.hasBuffer)
        assertEquals(time.position, time.buffered)
    }

    @Test fun unknownDurationKeepsClockButDoesNotInventAProgressFraction() {
        val time = PlaybackTimeline(7_000, Long.MIN_VALUE, 21_000)
        assertEquals(7_000L, time.position)
        assertFalse(time.hasBuffer)
        assertEquals(0f, time.fraction(time.position), 0f)
    }

    @Test fun endpointAndPreviewNeverCrossItemBoundaries() {
        val time = PlaybackTimeline(-1, 50_000, 120_000)
        assertEquals(0L, time.position)
        assertEquals(50_000L, time.buffered)
        assertEquals(0f, time.fraction(-1), 0f)
        assertEquals(1f, time.fraction(60_000), 0f)
        assertFalse(PlaybackTimeline(55_000, 50_000, 60_000).hasBuffer)
    }
}
