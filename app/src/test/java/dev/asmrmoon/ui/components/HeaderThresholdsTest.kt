package dev.asmrmoon.ui.components

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 模拟短列表滑到底后，标题每缩小一帧都会减少可滚动距离。 */
class HeaderThresholdsTest {
    @Test fun repeatedSwipesAtEndCollapseOnlyOnce() {
        for (scale in listOf(1f, 2.625f, 3.5f)) {
            val density = Density(scale)
            val thresholds = HeaderThresholds(density)
            fun target(offset: Int) = thresholds.target(0, with(density) { offset.dp.roundToPx() })
            var compact = false
            val transitions = mutableListOf<Boolean>()
            fun scroll(offset: Int) {
                val next = target(offset) ?: compact
                if (compact != next) transitions.add(next)
                compact = next
            }
            scroll(47)
            repeat(5) { for (offset in 48 downTo 28) scroll(offset) }
            scroll(13)
            assertEquals(listOf(true), transitions)
            scroll(12)
            scroll(0)
            assertEquals(listOf(true, false), transitions)
        }
    }

    @Test fun firstItemAndRestoredPositionsRespectBothBoundaries() {
        val thresholds = HeaderThresholds(Density(3.5f))
        assertEquals(true, thresholds.target(1, 0))
        assertEquals(true, thresholds.target(0, 168))
        assertNull(thresholds.target(0, 167))
        assertNull(thresholds.target(0, 43))
        assertEquals(false, thresholds.target(0, 42))
        assertEquals(false, thresholds.target(0, 0))
    }
}
