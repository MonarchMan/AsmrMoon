package dev.asmrmoon.ui.author

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.ui.components.cardPress
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.theme.colors

/** 矮横屏把头像移到名称左侧，给作品列表留出空间。字号放大时横幅可随内容增高。 */
@Composable
internal fun AuthorHeader(folder: MediaEntry, onClick: () -> Unit) {
    val compact = isShortLandscape()
    Box(Modifier.fillMaxWidth().heightIn(min = if (compact) 104.dp else 204.dp)
        .cardPress(onClick = onClick).clip(RoundedCornerShape(22.dp))) {
        // 主页横幅统一使用落日山水，站点头像只展示在独立头像位。
        MoonArt(null, Modifier.matchParentSize())
        val base = colors.background
        val fade = if (compact) Brush.horizontalGradient(
            0f to base.copy(alpha = .94f), .55f to base.copy(alpha = .85f), 1f to base.copy(alpha = .32f))
        else Brush.verticalGradient(
            0f to Color.Transparent, .32f to base.copy(alpha = .06f), .71f to base.copy(alpha = .90f), 1f to base)
        Box(Modifier.matchParentSize().background(fade))
        Row(Modifier.align(if (compact) Alignment.CenterStart else Alignment.BottomStart).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (compact) Cover(folder, Modifier.size(56.dp).clip(CircleShape))
            Column(Modifier.weight(1f)) {
                if (!compact) Cover(folder, Modifier.size(64.dp).clip(CircleShape))
                NameText(folder.name, color = colors.onBackground, fontSize = if (compact) 20.sp else 25.sp,
                    lineHeight = if (compact) 26.sp else 32.sp, fontWeight = FontWeight.Bold)
                Text("查看介绍 ›", color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}
