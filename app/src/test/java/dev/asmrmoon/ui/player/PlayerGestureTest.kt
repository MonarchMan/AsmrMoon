package dev.asmrmoon.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGestureTest {
    /** 距离相对于实际内容宽度。快速轻扫也必须满足最短行程和方向一致。 */
    @Test fun miniUsesContentWidthOrDeliberateFling() {
        assertFalse(commitMiniSwipe(59f, 200f, 0f))
        assertTrue(commitMiniSwipe(-60f, 200f, 0f))
        assertTrue(commitMiniSwipe(25f, 350f, 800f))
        assertFalse(commitMiniSwipe(25f, 350f, -800f))
        assertFalse(commitMiniSwipe(8f, 180f, 1400f))
        assertFalse(commitMiniSwipe(80f, 0f, 100f))
    }

    /** 有相邻曲目时内容紧跟手指。无曲目时仅显示边缘阻尼。 */
    @Test fun miniFollowsFingerAndBouncesAtEdge() {
        val item = dev.asmrmoon.model.MediaEntry("/a.wav", dev.asmrmoon.model.MediaType.AUDIO)
        val bar = MiniCarousel(null, item, androidx.compose.runtime.mutableFloatStateOf(640f))
        bar.drag(-305f, 3f)
        assertTrue(bar.offset == -305f)
        bar.drag(305f, 3f)
        assertTrue(bar.offset > 0f && bar.offset <= 36f)
    }

    @Test fun slowDragUsesDistance() {
        assertFalse(shouldDismissPlayer(40f, 0f))
        assertTrue(shouldDismissPlayer(64f, 0f))
    }

    @Test fun shortSwipeRequiresDownwardSpeedAndTravel() {
        assertTrue(shouldDismissPlayer(20f, 650f))
        assertFalse(shouldDismissPlayer(20f, -650f))
        assertFalse(shouldDismissPlayer(5f, 1200f))
    }
}
