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
import dev.asmrmoon.ui.theme.colors

private val destinations = listOf(
    "听听" to Icons.Outlined.Headphones,
    "世界" to Icons.Outlined.Explore,
    "我的" to Icons.Outlined.PersonOutline,
)

@Composable
internal fun MoonNavigation(tab: Int, select: (Int) -> Unit) {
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
            // Keep the full tab touch target. Draw feedback only behind its icon.
            Column(
                Modifier.weight(1f).selectable(selected, interactionSource = interactions,
                    indication = null, role = Role.Tab, onClick = { select(index) })
                    .heightIn(min = 64.dp).padding(vertical = 6.dp),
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
