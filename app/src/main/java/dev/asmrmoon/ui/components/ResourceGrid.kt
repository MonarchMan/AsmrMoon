package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import dev.asmrmoon.ui.theme.selectedSurface

/** 只按扣除页面边距后的宽度分列。切换筛选或翻页追加视频时，已有格子保持原宽。 */
internal fun gridColumns(availableDp: Int) = (availableDp / 80).coerceIn(3, 8)

/** 浏览、搜索和资料库共用一个网格偏好，根目录和排序模式由调用方保留列表。 */
@Composable
internal fun columnsFor(shell: Shell, width: Int): Int {
    val grid by shell.vm.settings.grid.collectAsStateWithLifecycle()
    return if (grid) gridColumns(width) else 1
}

/** 切换布局时保留当前可见资源，页头不计入资源行号。 */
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

/** 作品使用统一的正方形视口，视频由封面组件等比居中裁切。作者只保留长按菜单。 */
internal fun LazyListScope.resources(
    rows: List<MediaEntry>, shell: Shell, columns: Int, cloud: Boolean = false, showAuthor: Boolean = true,
    grouped: Boolean = false, subtitle: (MediaEntry) -> String? = { null },
) {
    if (columns == 1) {
        itemsIndexed(rows, key = { _, row -> row.path }) { index, row ->
            TrackRow(row, shell, rows, subtitle(row), cloud, showAuthor, groupIndex = index.takeIf { grouped })
        }
        return
    }
    items((rows.size + columns - 1) / columns, key = { rows[it * columns].path }) { line ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(columns) { column ->
                val entry = rows.getOrNull(line * columns + column)
                if (entry == null) Spacer(Modifier.weight(1f)) else {
                    val anchor = remember(entry.path) { Any() }
                    val folder = entry.kind == MediaType.FOLDER
                    val author = folder && authorOf(entry)?.path == entry.path
                    val open = resourceOpen(entry, shell, rows, cloud)
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .then(if (entry.path == shell.playback.path) Modifier.background(selectedSurface()) else Modifier)
                        .clickable(onClick = open),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val art = if (author) Modifier.widthIn(max = 68.dp) else Modifier
                        Box(art.fillMaxWidth().aspectRatio(1f)) {
                            MoonArt(entry, Modifier.matchParentSize().combinedClickable(onClick = open, onLongClickLabel = "更多操作",
                                onLongClick = { shell.ui.actions = anchor }), author)
                            Box(Modifier.align(Alignment.TopEnd)) {
                                ResourceMenu(shell, entry, rows, cloud, anchor = anchor,
                                    placement = if (author) MenuPlacement.LONG_PRESS else MenuPlacement.CORNER)
                            }
                        }
                        NameText(entry.title, Modifier.fillMaxWidth().padding(top = 5.dp), fontSize = 13.sp, lineHeight = 18.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (entry.path == shell.playback.path) colors.primary else colors.onSurface)
                        subtitle(entry)?.takeIf { it.isNotBlank() }?.let { Label(it) }
                        ResourceMeta(entry, shell)
                    }
                }
            }
        }
    }
}
