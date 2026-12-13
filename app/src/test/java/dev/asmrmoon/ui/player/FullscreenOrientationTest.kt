package dev.asmrmoon.ui.player

import android.content.pm.ActivityInfo
import dev.asmrmoon.playback.PlaybackState
import dev.asmrmoon.playback.videoAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 全屏只使用解码后的实际显示比例，加载占位和异常尺寸均不触发旋转。 */
class FullscreenOrientationTest {
    @Test fun portraitAndSquareStayUpright() {
        for (width in listOf(720, 1080, 1920)) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
                fullscreenOrientation(videoAspectRatio(width, 1920, 1f)))
        }
    }

    @Test fun landscapeUsesEffectivePixelAspectRatio() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            fullscreenOrientation(videoAspectRatio(1920, 1080, 1f)))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            fullscreenOrientation(videoAspectRatio(960, 1080, 1.5f)))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            fullscreenOrientation(videoAspectRatio(1440, 1080, .5f)))
    }

    @Test fun placeholderDoesNotRotateWindow() {
        val loading = PlaybackState()
        assertEquals(16f / 9, loading.aspect, .0001f)
        assertNull(fullscreenOrientation(loading.videoAspect))
        assertNull(videoAspectRatio(0, 1080, 1f))
        assertNull(videoAspectRatio(1080, 0, 1f))
        assertNull(videoAspectRatio(1080, 1920, Float.NaN))
        assertNull(videoAspectRatio(1080, 1920, Float.POSITIVE_INFINITY))
    }
}
