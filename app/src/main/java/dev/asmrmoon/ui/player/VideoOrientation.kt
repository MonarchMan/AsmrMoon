package dev.asmrmoon.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.provider.Settings
import android.view.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 竖向和方形视频使用竖屏，横向视频允许左右横转。画幅尚未确定时保持现状。 */
internal fun fullscreenOrientation(aspect: Float?): Int? = when {
    aspect == null -> null
    aspect <= 1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

/** 用进入时的窗口朝向和显示旋转区分正反方向，兼容自然朝向为横屏的设备。 */
internal fun fixedOrientation(orientation: Int, rotation: Int): Int? = when (orientation) {
    Configuration.ORIENTATION_PORTRAIT ->
        if (rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_90)
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    Configuration.ORIENTATION_LANDSCAPE ->
        if (rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_270)
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    else -> null
}

/** 只读系统自动旋转开关。无法读取时直接沿用系统策略。 */
private suspend fun Activity.rotationLocked() = withContext(Dispatchers.IO) {
    try {
        Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
    } catch (_: SecurityException) {
        false
    }
}

/** 一次全屏会话只记录一次原策略。仅在用户锁定旋转时记住需要回到的实际方向。 */
private data class VideoEntry(val policy: Int, val orientation: Int, val rotation: Int?, val fromPip: Boolean = false)

/** 方向恢复跨越全屏层的销毁。快速重新进入会取消未完成的恢复，继续使用最初的入口。 */
@Composable
internal fun VideoOrientation(activity: Activity, fullscreen: Boolean, pip: Boolean, aspect: Float?) {
    var entry by remember(activity) { mutableStateOf<VideoEntry?>(null) }
    val window = LocalWindowInfo.current
    val target = if (fullscreen && !pip) fullscreenOrientation(aspect) else null
    DisposableEffect(activity) {
        onDispose { entry?.let { activity.requestedOrientation = it.policy } }
    }
    LaunchedEffect(activity, fullscreen, pip, target) {
        // 1、首次确定画幅才接管方向。连播、尺寸更新和小窗展开都不能覆盖最初的入口。
        if (fullscreen && !pip) {
            if (target == null) return@LaunchedEffect
            val previous = entry
            if (previous == null) {
                val locked = !activity.isInMultiWindowMode && activity.rotationLocked()
                entry = VideoEntry(activity.requestedOrientation, activity.resources.configuration.orientation,
                    if (locked) activity.window.decorView.display?.rotation else null)
            } else if (previous.fromPip) {
                // 1.a、小窗展开回调早于桌面转场结束。此时抢先横转可能让系统把任务退回桌面。
                // 只在小窗返回时等待，期间退出全屏会取消本次请求。
                snapshotFlow { window.isWindowFocused }.first { it }
                delay(400)
                entry = previous.copy(fromPip = false)
            }
            if (activity.requestedOrientation != target) activity.requestedOrientation = target
            return@LaunchedEffect
        }
        val original = entry ?: return@LaunchedEffect
        val rotation = original.rotation
        // 2、部分设备会把交还控制权那一刻的方向当成新的锁定方向。先转回入口，再释放请求。
        if (!pip && !activity.isInMultiWindowMode && rotation != null && activity.rotationLocked()) {
            val display = activity.window.decorView.display
            val restore = fixedOrientation(original.orientation, rotation)
            if (restore != null && display != null) {
                // 快速退出时显示角度可能还没变，也要先覆盖已提交但尚未生效的全屏请求。
                activity.requestedOrientation = restore
                // 2.a、等待窗口和显示同时回正。系统忽略方向请求时也要及时交还控制权。
                withTimeoutOrNull(1200) {
                    do {
                        withFrameNanos { }
                    } while (display.rotation != rotation || activity.resources.configuration.orientation != original.orientation)
                }
            }
        }
        // 3、小窗只释放方向策略。仍处于全屏会话时保留入口，供展开后退出使用。
        activity.requestedOrientation = original.policy
        entry = if (fullscreen) original.copy(fromPip = true) else null
    }
}
