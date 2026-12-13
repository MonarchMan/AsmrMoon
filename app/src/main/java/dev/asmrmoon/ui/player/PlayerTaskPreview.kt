package dev.asmrmoon.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.theme.PlayerTheme
import dev.asmrmoon.ui.theme.colors

/** 供系统截取的静态任务卡片。复用播放器底图，避免最近任务暴露视频帧或显示无效的播放控件。 */
@Composable
internal fun PlayerTaskPreview(title: String) {
    PlayerTheme {
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
            PlayerBackdrop(Modifier.matchParentSize())
            Column(Modifier.safeDrawingPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                MoonArt(null, Modifier.sizeIn(maxWidth = 300.dp, maxHeight = 300.dp)
                    .fillMaxWidth(.85f).aspectRatio(1f).clip(RoundedCornerShape(22.dp)))
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.PictureInPictureAlt, null, tint = colors.primary)
                    Text("小窗播放", color = colors.primary, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
