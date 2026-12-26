package dev.asmrmoon.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Surface
import dev.asmrmoon.playback.PlaybackState
import dev.asmrmoon.playback.videoAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 全屏使用已确认的显示比例，加载占位和异常尺寸均不触发旋转。 */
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

    /** 手机既能从竖屏进入，也可能从左横屏或右横屏进入。 */
    @Test fun lockedPhoneRestoresTheSameEdge() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            fixedOrientation(Configuration.ORIENTATION_PORTRAIT, Surface.ROTATION_0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
            fixedOrientation(Configuration.ORIENTATION_PORTRAIT, Surface.ROTATION_180))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            fixedOrientation(Configuration.ORIENTATION_LANDSCAPE, Surface.ROTATION_90))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            fixedOrientation(Configuration.ORIENTATION_LANDSCAPE, Surface.ROTATION_270))
    }

    /** 横向为自然朝向时，零度和半圈均是横屏，窗口方向未知时不猜测。 */
    @Test fun naturallyWideDisplayUsesItsOwnRotation() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            fixedOrientation(Configuration.ORIENTATION_LANDSCAPE, Surface.ROTATION_0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            fixedOrientation(Configuration.ORIENTATION_LANDSCAPE, Surface.ROTATION_180))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            fixedOrientation(Configuration.ORIENTATION_PORTRAIT, Surface.ROTATION_270))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
            fixedOrientation(Configuration.ORIENTATION_PORTRAIT, Surface.ROTATION_90))
        assertNull(fixedOrientation(Configuration.ORIENTATION_UNDEFINED, Surface.ROTATION_0))
    }
}
