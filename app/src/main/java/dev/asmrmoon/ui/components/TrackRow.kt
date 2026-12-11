package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.modifiedDate

@Composable
internal fun TrackRow(entry: MediaEntry, shell: Shell, source: List<MediaEntry>, subtitle: String? = null, cloud: Boolean = false) {
    val folder = entry.kind == MediaType.FOLDER
    val active = shell.playback.path == entry.path
    val author = authorOf(entry)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
        if (folder) shell.folder(entry) else shell.start(entry, source)
    }.heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
        if (folder && author == null) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant), Alignment.Center) {
                Icon(Icons.Rounded.Folder, null, Modifier.size(32.dp), tint = colors.primary)
            }
        } else MoonArt(entry, Modifier.size(52.dp), author?.path == entry.path)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
            NameText(entry.title, fontWeight = FontWeight.Medium,
                color = if (active) colors.primary else colors.onSurface)
            val description = subtitle ?: if (folder) null else author?.name ?: entry.name.substringAfterLast('.').uppercase()
            if (!description.isNullOrBlank()) {
                if (author != null && author.path != entry.path) {
                    NameText(description, Modifier.clickable { shell.folder(author) },
                        color = colors.onSurfaceVariant, fontSize = MaterialTheme.typography.bodySmall.fontSize)
                } else Label(description)
            }
        }
        val date = remember(entry.modified) { modifiedDate(entry.modified) }
        val inlineDate = folder && (author == null || author.path == entry.path)
        if (inlineDate && date != null) UpdatedDate(date)
        Column(horizontalAlignment = Alignment.End) {
            if (!inlineDate && date != null) UpdatedDate(date, Modifier.padding(end = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) Icon(Icons.Rounded.GraphicEq, "当前作品", tint = colors.primary)
                if (!folder) {
                    val liked = entry.path in shell.liked
                    Glyph(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (liked) "取消本地收藏" else "加入本地收藏") { shell.vm.library.favorite(entry, !liked) }
                }
                Glyph(Icons.Rounded.MoreVert, "详情与收藏") { shell.details(entry, source, cloud) }
            }
        }
    }
}

@Composable
private fun UpdatedDate(date: String, modifier: Modifier = Modifier) {
    Text(date, modifier, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, color = colors.onSurfaceVariant)
}
