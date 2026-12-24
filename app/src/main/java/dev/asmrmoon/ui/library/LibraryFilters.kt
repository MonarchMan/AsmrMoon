package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.LocalSearch
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.compactSearch
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell

/** 资料库按「全部、视频、音频」排列。显式映射目录的类型编号，避免把视频与音频颠倒。 */
internal enum class LibraryMedia(val label: String, private val filter: Int) {
    ALL("全部", 0), VIDEO("视频", 2), AUDIO("音频", 1);

    /** 搜索与类型取交集，保留原有顺序，展示和创建队列使用同一份结果。 */
    fun applyTo(source: List<MediaEntry>, query: String): List<MediaEntry> {
        val rows = if (this == ALL) source else filterEntries(source, filter)
        val keyword = query.trim()
        return if (keyword.isEmpty()) rows else rows.filter { it.path.contains(keyword, ignoreCase = true) }
    }
}

/** 横屏空间充足时搜索和筛选同行。软键盘展开只改变布局，保留输入节点和光标。 */
@Composable
internal fun LibraryFilters(shell: Shell, width: Int, history: Boolean, query: String, update: (String) -> Unit,
    media: LibraryMedia, select: (LibraryMedia) -> Unit, sort: Int?, changeSort: (Int) -> Unit) {
    val editing = compactSearch(shell.ui.searchFocused)
    val inline = !editing && isShortLandscape() && width >= 540 * LocalDensity.current.fontScale
    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (inline) 2 else 1,
        horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Box(if (inline) Modifier.width((width * .52f).dp) else Modifier.fillMaxWidth()) {
            LocalSearch(shell, query, if (history) "搜索播放历史" else "搜索本地收藏", update)
        }
        if (!editing) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.weight(1f)) { MediaPicker(media, select) }
            if (sort != null) FavoriteSort(sort, changeSort)
        }
    }
}

/** 三个选项始终可见，空结果仍能直接切回全部。 */
@Composable
internal fun MediaPicker(media: LibraryMedia, select: (LibraryMedia) -> Unit) {
    SegmentedPicker(LibraryMedia.entries.map { it.label }, media.ordinal) { select(LibraryMedia.entries[it]) }
}

/** 本地排序不挤占额外一行。菜单勾选当前顺序，读屏也可在展开前获知。 */
@Composable
private fun FavoriteSort(sort: Int, change: (Int) -> Unit) {
    val labels = listOf("最近收藏", "名称", "作者")
    var open by remember { mutableStateOf(false) }
    Box(Modifier.semantics(mergeDescendants = true) { stateDescription = labels[sort] }) {
        Glyph(Icons.AutoMirrored.Rounded.Sort, "收藏排序") { open = true }
        DropdownMenu(open, { open = false }) {
            labels.forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, trailingIcon = {
                    if (index == sort) Icon(Icons.Rounded.Check, "已选中")
                }, onClick = { open = false; change(index) })
            }
        }
    }
}
