package dev.asmrmoon.ui.navigation

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.withTimeoutOrNull

private const val ExitWindowMs = 2_000L
private const val ExitHint = "再次返回即可退出应用"

/** 按两次已完成的返回计算时间，提示动画或主线程延迟不能延长有效期。 */
internal fun exitTimeLeft(first: Long?, now: Long): Long {
    if (first == null || now < first) return 0L
    return (ExitWindowMs - (now - first)).coerceAtLeast(0L)
}

/** 仅听听根页可以确认退出。切换页面、打开播放器或离开前台都会撤销本次提示。 */
@Composable
internal fun RootExitHandler(eligible: Boolean, notices: SnackbarHostState, exit: () -> Unit) {
    var first by remember(eligible) { mutableStateOf<Long?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { first = null }

    // 1、转场中没有上层接管的返回只消耗一次，避免直接结束宿主、露出下层入口。
    BackHandler {
        if (!eligible) return@BackHandler
        val now = SystemClock.elapsedRealtime()
        if (exitTimeLeft(first, now) > 0 && notices.currentSnackbarData?.visuals?.message == ExitHint) {
            first = null
            exit()
        } else {
            first = now
        }
    }

    // 2、复用全局顶部提示。超时、手动关闭或被新提示替换时，同步结束确认。
    LaunchedEffect(first) {
        val started = first ?: return@LaunchedEffect
        notices.currentSnackbarData?.dismiss()
        withTimeoutOrNull(exitTimeLeft(started, SystemClock.elapsedRealtime())) {
            notices.showSnackbar(ExitHint)
        }
        if (first == started) first = null
    }
}
