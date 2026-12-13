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
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun AuthorHeader(folder: MediaEntry, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(204.dp).clip(RoundedCornerShape(22.dp))
        .clickable(onClick = onClick)) {
        // 主页横幅统一使用落日山水，站点头像只展示在独立头像位。
        MoonArt(null, Modifier.matchParentSize())
        val base = colors.background
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .32f to base.copy(alpha = .06f), .71f to base.copy(alpha = .90f), 1f to base)))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Cover(folder, Modifier.size(64.dp).clip(CircleShape))
            NameText(folder.name, color = colors.onBackground, fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
            Text("查看介绍 ›", color = colors.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}
