package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

internal fun gridColumns(availableDp: Int, video: Boolean) =
    if (video) (availableDp / 155).coerceIn(2, 5) else (availableDp / 80).coerceIn(3, 8)

@Composable
internal fun columnsFor(shell: Shell, rows: List<MediaEntry>, width: Int): Int {
    val grid by shell.vm.settings.grid.collectAsStateWithLifecycle()
    if (!grid) return 1
    return gridColumns(width, rows.any { it.kind == MediaType.VIDEO || it.kind == MediaType.HLS })
}

// Preserve the first visible resource when settings change the number of items per row.
@Composable
internal fun RememberGridAnchor(list: LazyListState, columns: Int, headerCount: Int, count: Int) {
    var previous by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(columns, count > 0) {
        if (count == 0) return@LaunchedEffect
        if (previous > 0 && previous != columns && list.firstVisibleItemIndex >= headerCount) {
            val first = ((list.firstVisibleItemIndex - headerCount) * previous).coerceAtMost(count - 1)
            list.scrollToItem(headerCount + first / columns)
        }
        previous = columns
    }
}

internal fun LazyListScope.resources(
    rows: List<MediaEntry>, shell: Shell, columns: Int, cloud: Boolean = false,
    subtitle: (MediaEntry) -> String? = { null },
) {
    if (columns == 1) {
        items(rows, key = { it.path }) { row -> TrackRow(row, shell, rows, subtitle(row), cloud) }
        return
    }
    items((rows.size + columns - 1) / columns, key = { rows[it * columns].path }) { line ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(columns) { column ->
                val entry = rows.getOrNull(line * columns + column)
                if (entry == null) Spacer(Modifier.weight(1f)) else {
                    val folder = entry.kind == MediaType.FOLDER
                    val author = folder && authorOf(entry)?.path == entry.path
                    val video = entry.kind == MediaType.VIDEO || entry.kind == MediaType.HLS
                    val open = { if (folder) shell.folder(entry) else shell.start(entry, rows) }
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = open),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val art = if (author) Modifier.widthIn(max = 68.dp).fillMaxWidth().aspectRatio(1f)
                            else Modifier.fillMaxWidth().aspectRatio(if (video) 16f / 9 else 1f)
                        MoonArt(entry, art.combinedClickable(onClick = open, onLongClickLabel = "详情与收藏",
                            onLongClick = { shell.details(entry, rows, cloud) }), author)
                        Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            NameText(entry.title, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = if (entry.path == shell.playback.path) colors.primary else colors.onSurface)
                            if (!author && columns <= 3) {
                                Glyph(Icons.Rounded.MoreVert, "详情与收藏") { shell.details(entry, rows, cloud) }
                            }
                        }
                        subtitle(entry)?.takeIf { it.isNotBlank() }?.let { Label(it) }
                    }
                }
            }
        }
    }
}
