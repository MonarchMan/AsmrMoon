package dev.asmrmoon.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.player.MiniPlayer
import dev.asmrmoon.ui.theme.colors

private val destinations = listOf(
    "听听" to Icons.Outlined.Headphones,
    "世界" to Icons.Outlined.Explore,
    "我的" to Icons.Outlined.PersonOutline,
)

/** 横屏左侧保留三个等宽入口，右侧至少给迷你条留出封面、标题和三个按钮的空间。 */
internal fun navigationWidth(availableDp: Int): Int =
    (availableDp / 3).coerceIn(3 * 48, 3 * 92)

/** 外壳已经扣除系统导航栏。短横屏把两层合为一行，极窄分屏不足以容纳时保留上下布局。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackNavigation(shell: Shell, current: MediaEntry?, tab: Int, short: Boolean, select: (Int) -> Unit) {
    if (!short) {
        if (current != null) MiniPlayer(shell, current)
        MoonNavigation(tab, select)
        return
    }
    BoxWithConstraints(Modifier.widthIn(max = 960.dp).fillMaxWidth().padding(horizontal = 8.dp)
        .recalculateWindowInsets().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center) {
        val width = navigationWidth(maxWidth.value.toInt()).dp
        when {
            current == null -> Box(Modifier.widthIn(max = 420.dp)) { MoonNavigation(tab, select, compact = true) }
            maxWidth < 416.dp -> Column {
                MiniPlayer(shell, current, compact = true)
                MoonNavigation(tab, select, compact = true)
            }
            else -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(width)) { MoonNavigation(tab, select, compact = true) }
                Box(Modifier.weight(1f)) { MiniPlayer(shell, current, compact = true) }
            }
        }
    }
}

/** 入口整列可点击，选中反馈只绘制在图标背后。 */
@Composable
private fun MoonNavigation(tab: Int, select: (Int) -> Unit, compact: Boolean = false) {
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        destinations.forEachIndexed { index, (label, icon) ->
            val selected = tab == index
            val interactions = remember { MutableInteractionSource() }
            val pressed by interactions.collectIsPressedAsState()
            val focused by interactions.collectIsFocusedAsState()
            val tint by animateColorAsState(
                if (selected) colors.primary else colors.onSurfaceVariant, tween(160), label = "导航颜色"
            )
            val highlight by animateFloatAsState(
                when {
                    pressed || focused -> .19f
                    selected -> .11f
                    else -> 0f
                }, tween(if (pressed) 70 else 160), label = "导航底色"
            )
            val scale by animateFloatAsState(
                if (pressed) .9f else 1f, tween(if (pressed) 70 else 140), label = "导航按压"
            )
            Column(
                Modifier.weight(1f).selectable(selected, interactionSource = interactions,
                    indication = null, role = Role.Tab, onClick = { select(index) })
                    .heightIn(min = if (compact) 56.dp else 64.dp).padding(vertical = if (compact) 3.dp else 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(52.dp, 30.dp).background(colors.primary.copy(alpha = highlight), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(27.dp).graphicsLayer { scaleX = scale; scaleY = scale }, tint = tint)
                }
                Spacer(Modifier.height(2.dp))
                Text(label, color = tint, fontSize = 11.sp, lineHeight = 16.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
