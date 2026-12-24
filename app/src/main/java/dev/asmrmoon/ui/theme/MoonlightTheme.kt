package dev.asmrmoon.ui.theme

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.asmrmoon.model.Appearance

internal val colors @Composable get() = MaterialTheme.colorScheme

/** 保留应用选择的外观。完整播放器独立使用深色前景，仍能区分晨光和月夜的氛围光。 */
internal val LocalNight = staticCompositionLocalOf { false }

internal val nightColors = darkColorScheme(
    background = Color(0xff101119), surface = Color(0xff1b1d2a), surfaceVariant = Color(0xff2c2b46),
    onSurface = Color(0xfff5f4fc), onBackground = Color(0xfff5f4fc), onSurfaceVariant = Color(0xffb0b1c8),
    primary = Color(0xffc8bcff), onPrimary = Color(0xff241b43), secondary = Color(0xff8cdbca),
    error = Color(0xffffb3b7), outlineVariant = Color(0xff303342),
)

private val dayColors = lightColorScheme(
    background = Color(0xfff6f6fa), surface = Color.White, surfaceVariant = Color(0xffece9f9),
    onSurface = Color(0xff1e1d2c), onBackground = Color(0xff1e1d2c), onSurfaceVariant = Color(0xff626479),
    primary = Color(0xff624bb3), onPrimary = Color.White, secondary = Color(0xff176b60),
    error = Color(0xffa42e40), outlineVariant = Color(0xffdfe1ec),
)

/** 播放详情和面板始终使用月夜前景色，避免改变底层页面及迷你条的外观。 */
@Composable
internal fun PlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = nightColors) {
        CompositionLocalProvider(LocalContentColor provides nightColors.onBackground, content = content)
    }
}

@Composable
internal fun MoonlightTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.NIGHT -> true
        Appearance.DAY -> false
    }
    CompositionLocalProvider(LocalNight provides dark) {
        MaterialTheme(colorScheme = if (dark) nightColors else dayColors, content = content)
    }
}

/** 统一交接横屏、全屏和小窗的系统栏，避免全屏退出时再次显示横屏已收起的手势条。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemBarAppearance(dark: Boolean, wide: Boolean, fullscreen: Boolean, pip: Boolean, darkNavigation: Boolean) {
    val activity = LocalActivity.current ?: return
    val window = activity.window
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val bars = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    val defaultBehavior = remember(bars) { bars.systemBarsBehavior }
    // 1、以显示时的尺寸判断导航方式，隐藏后仍能识别手势条。三键导航和分屏保留系统操作区。
    val gestureBar = wide && !activity.isInMultiWindowMode &&
        WindowInsets.navigationBarsIgnoringVisibility.getBottom(density) > 0 &&
        WindowInsets.tappableElementIgnoringVisibility.getBottom(density) == 0
    val hidden = when {
        fullscreen -> WindowInsetsCompat.Type.systemBars()
        gestureBar -> WindowInsetsCompat.Type.navigationBars()
        else -> 0
    }
    // 2、小窗由系统接管。主题或播放器底色变化时不打断用户刚刚上划唤出的系统栏。
    LaunchedEffect(bars, hidden, pip, configuration.orientation) {
        if (pip) return@LaunchedEffect
        bars.systemBarsBehavior = if (hidden == 0) defaultBehavior
            else WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val visible = WindowInsetsCompat.Type.systemBars() and hidden.inv()
        if (visible != 0) bars.show(visible)
        if (hidden != 0) bars.hide(hidden)
    }
    // 3、左右横屏互转时 orientation 不变，但边到边窗口仍会重设图标。跟随完整窗口配置校准颜色。
    DisposableEffect(bars, dark, darkNavigation, hidden, pip, configuration) {
        fun applyAppearance() {
            bars.isAppearanceLightStatusBars = !dark
            // 纵向浮层先经过导航栏，最后才覆盖状态栏，两个区域独立交接前景色。
            bars.isAppearanceLightNavigationBars = !darkNavigation
        }
        applyAppearance()
        // 下一帧再校准一次，切页时撤销旧页面尚未执行的回调。
        val pending = view.doOnPreDraw { applyAppearance() }
        onDispose { pending.removeListener() }
    }
}
