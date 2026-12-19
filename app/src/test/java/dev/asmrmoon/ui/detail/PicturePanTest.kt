package dev.asmrmoon.ui.detail

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** 放大附件后旋转不应继续沿用旧窗口的像素边界。 */
class PicturePanTest {
    private val portrait = IntSize(400, 800)
    private val landscape = IntSize(800, 400)

    @Test fun portraitImageRetainsCenterAndRecentersShortAxis() {
        val shift = picturePan(portrait, landscape, 3f, Offset(-360f, 600f), portrait)
        assertEquals(0f, shift.x, .01f)
        assertEquals(300f, shift.y, .01f)
    }

    @Test fun landscapeImageCannotLeaveWindowAfterPortraitRotation() {
        val shift = picturePan(landscape, portrait, 2f, Offset(400f, 200f), landscape)
        assertEquals(200f, shift.x, .01f)
        assertEquals(0f, shift.y, .01f)
    }

    @Test fun fitAndEmptyViewportResetPan() {
        val shift = Offset(120f, 160f)
        assertEquals(Offset.Zero, picturePan(landscape, portrait, 1f, shift))
        assertEquals(Offset.Zero, picturePan(landscape, portrait, 4f, shift, IntSize.Zero))
    }
}
