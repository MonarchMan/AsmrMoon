package dev.asmrmoon.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    val large = back == null && !compact
    val height by androidx.compose.animation.core.animateDpAsState(if (large) 72.dp else 52.dp, label = "标题高度")
    val size by androidx.compose.animation.core.animateFloatAsState(if (large) 32f else 20f, label = "标题字号")
    Row(Modifier.fillMaxWidth().heightIn(min = height),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) Glyph(Icons.AutoMirrored.Rounded.ArrowBack, "返回", action = back)
        NameText(title, Modifier.weight(1f), fontSize = size.sp,
            fontWeight = FontWeight.Bold)
        actions()
    }
}

@Composable
internal fun Section(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
        action()
    }
}

internal val MenuRowInset = 14.dp

@Composable
internal fun MenuRow(icon: ImageVector, title: String, value: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 58.dp).padding(horizontal = MenuRowInset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = colors.primary)
        Text(title, Modifier.weight(1f))
        if (value.isNotBlank()) Label(value, Modifier.widthIn(max = 130.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}
