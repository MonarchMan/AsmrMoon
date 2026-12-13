package dev.asmrmoon.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** 画幅变化只能缩放媒体，不能额外占用已经分配给进度栏和控制组的高度。 */
class PlayerLayoutTest {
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
