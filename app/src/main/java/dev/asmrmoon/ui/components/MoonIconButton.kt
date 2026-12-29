package dev.asmrmoon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.theme.colors

/** 点击与焦点留在原始热区，只对内层图形应用按压反馈。用于已有布局的图标组。 */
@Composable
internal fun Modifier.iconAction(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val press = rememberPress()
    return pressClick(press, enabled, role = Role.Button, onClick = onClick).iconPress(press)
}

/** 统一图标按钮。只在主操作指定底色时绘制常驻圆底，图形和底板同步缩放。 */
@Composable
internal fun MoonIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    containerColor: Color = Color.Transparent, contentColor: Color = LocalContentColor.current,
    content: @Composable () -> Unit,
) {
    val plate = if (containerColor == Color.Transparent) Modifier else Modifier.background(containerColor, CircleShape)
    val tint = if (enabled) contentColor else contentColor.copy(alpha = contentColor.alpha * .38f)
    Box(modifier.iconAction(enabled, onClick).sizeIn(minWidth = 48.dp, minHeight = 48.dp).then(plate),
        contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides tint, content = content)
    }
}

/** 带文案的轻量工具按钮沿用文字按钮的字级和内边距，图文共用一次点击和反馈。 */
@Composable
internal fun MoonIconLabel(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    contentColor: Color = colors.primary, content: @Composable RowScope.() -> Unit,
) {
    MoonIconButton(onClick, modifier, enabled, contentColor = if (enabled) contentColor else colors.onSurface) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row(Modifier.padding(ButtonDefaults.TextButtonContentPadding),
                verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}
