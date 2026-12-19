package dev.asmrmoon.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun Glyph(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .88f else 1f, tween(if (pressed) 65 else 150), label = "图标按压")
    IconButton(onClick = action, enabled = enabled, interactionSource = source) {
        Icon(icon, label, Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
    }
}

@Composable
internal fun Label(text: String, modifier: Modifier = Modifier, lines: Int = 1) {
    Text(text, modifier, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Header(title: String, back: (() -> Unit)? = null, compact: Boolean = false,
                    actions: @Composable RowScope.() -> Unit = {}) {
    // 短横屏直接使用收起态，避免列表一滚动就改变可见高度。
    val short = isShortLandscape()
    val large = back == null && !compact && !short
    val height by androidx.compose.animation.core.animateDpAsState(when {
        short -> 48.dp
        large -> 72.dp
        else -> 52.dp
    }, label = "标题高度")
    val size by androidx.compose.animation.core.animateFloatAsState(if (large) 32f else 20f, label = "标题字号")
    Row(Modifier.fillMaxWidth().heightIn(min = height),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) BackChevron(back)
        NameText(title, Modifier.weight(1f), fontSize = size.sp,
            fontWeight = FontWeight.Bold)
        actions()
    }
}

@Composable
internal fun Section(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        action()
    }
}

internal val MenuRowInset = 14.dp

/** 共用单折线返回图标，保留系统方向镜像、读屏标签及 48 dp 热区。 */
@Composable
internal fun BackChevron(back: () -> Unit) =
    Glyph(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "返回", action = back)

/** 功能图标使用同色浅底，行内容不随图标着色。 */
@Composable
internal fun MenuIcon(icon: ImageVector, tint: Color = colors.primary) {
    Box(Modifier.size(32.dp).background(tint.copy(alpha = .11f), RoundedCornerShape(10.dp)), Alignment.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
    }
}

@Composable
internal fun MenuRow(icon: ImageVector, title: String, value: String = "", tint: Color = colors.primary, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = if (isShortLandscape()) 48.dp else 54.dp)
        .padding(horizontal = MenuRowInset, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MenuIcon(icon, tint)
        Text(title, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 21.sp)
        if (value.isNotBlank()) NameText(value, Modifier.widthIn(max = 112.dp), color = colors.onSurfaceVariant, fontSize = 13.sp)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}
