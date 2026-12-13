package dev.asmrmoon.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** 确保扩大视频预读窗口不会增加流量计费网络和仅听模式的预读目标。 */
class StreamLoadControlTest {
    @Test fun onlyUnmeteredVideoUsesExtendedWindow() {
        assertEquals(90_000, forwardBufferLimitMs(video = true, unmetered = true))
        assertEquals(50_000, forwardBufferLimitMs(video = true, unmetered = false))
        assertEquals(50_000, forwardBufferLimitMs(video = false, unmetered = true))
        assertEquals(50_000, forwardBufferLimitMs(video = false, unmetered = false))
    }
}
