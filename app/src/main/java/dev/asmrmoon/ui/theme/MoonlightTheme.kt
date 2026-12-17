package dev.asmrmoon.ui.theme

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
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

/** 系统栏跟随最上层页面。完整播放器可在晨光主题下单独使用浅色图标。 */
@Composable
internal fun SystemBarAppearance(dark: Boolean, fullscreen: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val orientation = LocalConfiguration.current.orientation
    // 横竖屏切换会按系统主题重设边到边窗口。即使播放页底色未变，也要恢复图标对比度。
    DisposableEffect(window, view, dark, fullscreen, orientation) {
        fun applyAppearance() {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        applyAppearance()
        // 等全屏层完成系统栏显隐后再校准一次，切页时撤销旧页面尚未执行的回调。
        val pending = view.doOnPreDraw { applyAppearance() }
        onDispose { pending.removeListener() }
    }
}
