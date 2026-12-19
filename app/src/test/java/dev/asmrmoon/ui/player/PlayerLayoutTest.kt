package dev.asmrmoon.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** 验证播放页转场时的状态栏覆盖范围，以及不同画幅下的可用高度。 */
class PlayerLayoutTest {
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
