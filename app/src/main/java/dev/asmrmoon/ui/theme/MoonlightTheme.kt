package dev.asmrmoon.ui.theme

import android.app.Activity
import androidx.compose.foundation.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.asmrmoon.model.Appearance

internal val colors @Composable get() = MaterialTheme.colorScheme

@Composable
internal fun MoonlightTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.NIGHT -> true
        Appearance.DAY -> false
    }
    val scheme = if (dark) darkColorScheme(
        background = Color(0xff101119), surface = Color(0xff191b27), surfaceVariant = Color(0xff25283a),
        onSurface = Color(0xfff3f3f9), onBackground = Color(0xfff3f3f9), onSurfaceVariant = Color(0xffb2b5ca),
        primary = Color(0xffc8bcff), onPrimary = Color(0xff241b43), secondary = Color(0xff8cdbca),
        error = Color(0xffffb3b7), outlineVariant = Color(0xff303342),
    ) else lightColorScheme(
        background = Color(0xfff8f8fc), surface = Color.White, surfaceVariant = Color(0xffececf5),
        onSurface = Color(0xff191a26), onBackground = Color(0xff191a26), onSurfaceVariant = Color(0xff5a6075),
        primary = Color(0xff5944a5), onPrimary = Color.White, secondary = Color(0xff176b60),
        error = Color(0xffa42e40), outlineVariant = Color(0xffdfe1ec),
    )
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let {
            WindowCompat.getInsetsController(it, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
