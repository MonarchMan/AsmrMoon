package dev.asmrmoon.playback

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 使用播放服务创建的真实加载策略，覆盖预读、起播、卡顿恢复与回退边界。 */
@androidx.annotation.OptIn(UnstableApi::class)
class StreamLoadControlTest {
    private val player = PlayerId.UNSET
    private val control = streamLoadControl().apply { onPrepared(player) }

    /** 模拟点播作品在同一个媒体周期内的可播放时长，Media3 使用微秒。 */
    private fun buffer(ms: Long, speed: Float = 1f, rebuffering: Boolean = false) = LoadControl.Parameters(
        player, Timeline.EMPTY, MediaSource.MediaPeriodId("track"), 0L, ms * 1_000L, speed,
        true, rebuffering, C.TIME_UNSET, C.TIME_UNSET,
    )

    @Test fun fillsThreeMinutesAndRefillsOnlyBelowThreshold() {
        assertTrue(control.shouldContinueLoading(buffer(0)))
        assertTrue(control.shouldContinueLoading(buffer(179_999)))
        assertFalse(control.shouldContinueLoading(buffer(180_000)))
        assertFalse(control.shouldContinueLoading(buffer(150_000)))
        assertTrue(control.shouldContinueLoading(buffer(149_999)))
    }

    @Test fun doubleSpeedRefillsEarlierWithoutExceedingThreeMinutes() {
        assertTrue(control.shouldContinueLoading(buffer(179_999, speed = 2f)))
        assertFalse(control.shouldContinueLoading(buffer(180_000, speed = 2f)))
    }

    @Test fun startupRecoveryAndBackBufferStayIndependentOfForwardWindow() {
        assertFalse(control.shouldStartPlayback(buffer(999)))
        assertTrue(control.shouldStartPlayback(buffer(1_000)))
        assertFalse(control.shouldStartPlayback(buffer(1_999, rebuffering = true)))
        assertTrue(control.shouldStartPlayback(buffer(2_000, rebuffering = true)))
        assertEquals(30_000_000L, control.getBackBufferDurationUs(player))
        assertTrue(control.retainBackBufferFromKeyframe(player))
    }
}
