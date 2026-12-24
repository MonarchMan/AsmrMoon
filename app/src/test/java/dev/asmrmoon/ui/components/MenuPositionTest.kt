package dev.asmrmoon.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/** 用不对称安全区模拟横屏开孔和底部手势区。 */
class MenuPositionTest {
    private val position = MenuPosition(IntRect(36, 24, 12, 48))
    private val window = IntSize(720, 384)
    private val menu = IntSize(160, 144)

    @Test fun opensBelowAndAlignsToValueEnd() {
        val anchor = IntRect(60, 30, 668, 86)
        assertEquals(IntOffset(508, 86), position.calculatePosition(anchor, window, LayoutDirection.Ltr, menu))
        assertEquals(IntOffset(60, 86), position.calculatePosition(anchor, window, LayoutDirection.Rtl, menu))
    }

    @Test fun opensAboveFooterAndAvoidsSideCutout() {
        val anchor = IntRect(46, 280, 94, 336)
        assertEquals(IntOffset(36, 136), position.calculatePosition(anchor, window, LayoutDirection.Ltr, menu))
        assertEquals(1f, position.origin.pivotFractionY, .001f)
    }

    @Test fun fullHeightMenuStaysInsideSafeBounds() {
        val anchor = IntRect(650, 130, 720, 184)
        assertEquals(IntOffset(548, 24),
            position.calculatePosition(anchor, window, LayoutDirection.Ltr, IntSize(160, 312)))
    }
}
