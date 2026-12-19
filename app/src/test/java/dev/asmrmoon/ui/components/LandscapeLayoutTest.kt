package dev.asmrmoon.ui.components

import dev.asmrmoon.ui.navigation.navigationWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 覆盖横屏底栏的空间下限，以及旋转时不同数量的目录表头对资源位置的影响。 */
class LandscapeLayoutTest {
    @Test fun compactBarLeavesRoomForNavigationAndPlayer() {
        for (width in 416..960) {
            val navigation = navigationWidth(width)
            assertTrue(navigation >= 3 * 48)
            assertTrue(width - navigation >= 272)
        }
    }

    @Test fun keepsFirstVisibleWorkInNewRow() {
        // 两行表头，竖屏第 6 行开头是第 21 件作品，横屏八列时应出现在第 3 行。
        assertEquals(4, gridAnchorRow(7, 4, 8, 2, 21))
        assertEquals(6, gridAnchorRow(4, 8, 4, 2, 21))
        assertEquals(18, gridAnchorRow(4, 8, 1, 2, 21))
    }

    @Test fun ignoresHeadersAttachmentsAndFirstLoad() {
        assertNull(gridAnchorRow(1, 4, 8, 2, 55))
        assertNull(gridAnchorRow(5, 8, 4, 2, 24))
        assertNull(gridAnchorRow(2, 0, 8, 2, 24))
        assertNull(gridAnchorRow(3, 8, 8, 2, 24))
    }
}
