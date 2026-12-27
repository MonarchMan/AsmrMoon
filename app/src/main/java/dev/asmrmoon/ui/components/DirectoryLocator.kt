package dev.asmrmoon.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavBackStackEntry
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.navigation.NavigationCoordinator
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** 按资源身份换算真实行号。目录页头与作品筛选栏各占一行，网格按整行滚动。 */
internal fun locationRow(index: Int, columns: Int, headers: Int) = headers + index / columns

/** 原位定位只闪亮一个作品。拖动列表或离开目录后不再抢走用户的位置。 */
@Composable
internal fun rememberDirectoryHighlight(
    entry: NavBackStackEntry, list: LazyListState, rows: List<MediaEntry>, columns: Int, headers: Int,
    ready: Boolean, more: Boolean = false, load: () -> Unit = {}, missing: () -> Unit,
): String? {
    val handle = entry.savedStateHandle
    val flow = remember(entry) { handle.getStateFlow<String?>(NavigationCoordinator.LOCATE, null) }
    val path by flow.collectAsStateWithLifecycle()
    val lifecycle by entry.lifecycle.currentStateAsState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var highlight by remember(entry) { mutableStateOf<String?>(null) }
    val index = remember(path, rows) { if (path == null) -1 else rows.indexOfFirst { it.path == path } }
    LaunchedEffect(path, lifecycle, dragged, ready, index, columns, headers, more, rows.size) {
        val target = path ?: return@LaunchedEffect
        if (dragged || lifecycle < Lifecycle.State.STARTED) {
            handle[NavigationCoordinator.LOCATE] = null
            return@LaunchedEffect
        }
        if (!ready || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        // 1、只在本目录继续翻页，遇到失败停留在原有重试入口。
        if (index < 0) {
            if (more) load() else {
                handle[NavigationCoordinator.LOCATE] = null
                missing()
            }
            return@LaunchedEffect
        }
        // 2、等待真实列数与内容完成测量。已完整露出的行不移动，远距离定位不逐行掠过。
        val row = locationRow(index, columns, headers)
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > row }
        val layout = list.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.index == row }
        if (visible == null || visible.offset < layout.viewportStartOffset ||
            visible.offset + visible.size > layout.viewportEndOffset) {
            val inset = (layout.viewportEndOffset - layout.viewportStartOffset) / 4
            list.scrollToItem(row, -inset)
        }
        if (handle.get<String>(NavigationCoordinator.LOCATE) == target) {
            handle[NavigationCoordinator.LOCATE] = null
            highlight = target
        }
    }
    LaunchedEffect(highlight) {
        if (highlight != null) {
            delay(1400)
            highlight = null
        }
    }
    return highlight
}

/** 绘制在原有内容和播放选中态之上，不改变布局、点击区域和长按反馈。 */
@Composable
internal fun Modifier.directoryHighlight(active: Boolean): Modifier {
    if (!active) return this
    val alpha = remember { Animatable(0f) }
    val tint = colors.primary
    LaunchedEffect(alpha) {
        alpha.animateTo(.19f, tween(140))
        delay(340)
        alpha.animateTo(0f, tween(760))
    }
    return drawWithContent {
        drawContent()
        drawRoundRect(tint.copy(alpha = alpha.value), cornerRadius = CornerRadius(14.dp.toPx()))
    }
}
