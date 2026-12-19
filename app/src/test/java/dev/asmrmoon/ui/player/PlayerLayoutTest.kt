package dev.asmrmoon.ui.player

import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.detail.useSplitDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证播放页转场时的状态栏覆盖范围，以及不同画幅下的可用高度。 */
class PlayerLayoutTest {
    @Test fun fullscreenQueueKeepsTheTopActionsClear() {
        assertEquals(124.dp, fullscreenQueueHeight(256.dp, 0.dp, 20.dp))
        assertEquals(176.dp, fullscreenQueueHeight(320.dp, 12.dp, 20.dp))
        assertEquals(308.dp, fullscreenQueueHeight(914.dp, 48.dp, 20.dp))
    }

    @Test fun narrowLandscapeKeepsMediaAndInfoSideBySide() {
        assertTrue(useSplitDetail(480.dp, 320.dp))
        assertTrue(useSplitDetail(568.dp, 320.dp))
        assertTrue(useSplitDetail(914.dp, 411.dp))
        assertFalse(useSplitDetail(479.dp, 320.dp))
        assertFalse(useSplitDetail(570.dp, 480.dp))
        assertFalse(useSplitDetail(411.dp, 914.dp))
    }

    @Test fun shortPlayerOnlyMovesInfoWhenControlsWouldClipIt() {
        assertFalse(moveInfoBelowMedia(220.dp, 1f))
        assertTrue(moveInfoBelowMedia(219.dp, 1f))
        assertTrue(moveInfoBelowMedia(250.dp, 2f))
        assertFalse(moveInfoBelowMedia(310.dp, 2f))
    }

    @Test fun fullscreenControlsAvoidTheFooterAndStopBeforeTheHeader() {
        assertEquals(0.dp, fullscreenControlLift(411.dp, 128.dp))
        assertEquals(2.dp, fullscreenControlLift(320.dp, 128.dp))
        assertEquals(36.dp, fullscreenControlLift(320.dp, 162.dp))
        assertEquals(38.dp, fullscreenControlLift(240.dp, 200.dp))
        assertEquals(0.dp, fullscreenControlLift(100.dp, 104.dp))
    }

    @Test fun statusBarFollowsDragAndReturn() {
        assertEquals(1f, playerStatusBarCoverage(1f, 1600, 100), .001f)
        assertEquals(.5f, playerStatusBarCoverage(.96875f, 1600, 100), .001f)
        assertEquals(0f, playerStatusBarCoverage(.9375f, 1600, 100), .001f)
        assertEquals(0f, playerStatusBarCoverage(.6f, 1600, 100), .001f)
    }

    @Test fun hiddenStatusBarUsesPlayerProgress() {
        assertEquals(.75f, playerStatusBarCoverage(.75f, 1600, 0), .001f)
    }

    @Test fun wideVideoUsesOnlyItsNaturalHeight() {
        assertEquals(198.dp, inlineVideoHeight(352.dp, 398.dp, 16f / 9f))
    }

    @Test fun portraitAndSquareRespectTheActualRemainingHeight() {
        assertEquals(398.dp, inlineVideoHeight(352.dp, 398.dp, 9f / 16f))
        assertEquals(280.dp, inlineVideoHeight(352.dp, 280.dp, 1f))
    }

    @Test fun shortWindowDoesNotForceAMinimumHeightOrRoundUp() {
        assertEquals(102.5.dp, inlineVideoHeight(352.dp, 102.5.dp, 9f / 16f))
        assertEquals(0.dp, inlineVideoHeight(352.dp, 0.dp, 16f / 9f))
    }
}
