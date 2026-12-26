package dev.asmrmoon.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.*
import kotlinx.coroutines.delay

/** 拖动过程中只改变目标位置。松开后按相邻的站点路径提交一次，取消不会写入。 */
internal class FavoriteDrag {
    var moving by mutableStateOf<String?>(null)
    var destination by mutableStateOf<String?>(null)
    var pointer by mutableFloatStateOf(0f)
    fun reset() { moving = null; destination = null }
    fun target(list: LazyListState) {
        destination = list.layoutInfo.visibleItemsInfo.filter { it.key is String }
            .minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - pointer) }?.key as? String
    }
}

/** 靠近边缘时持续滚动，移出屏幕也能调整到更远的位置。 */
@Composable
internal fun FollowDrag(drag: FavoriteDrag, list: LazyListState) {
    LaunchedEffect(drag, drag.moving) {
        if (drag.moving == null) return@LaunchedEffect
        while (true) {
            val end = list.layoutInfo.viewportEndOffset
            val step = when {
                drag.pointer < end * .1f -> -16f
                drag.pointer > end * .9f -> 16f
                else -> 0f
            }
            if (step != 0f && list.scrollBy(step) != 0f) drag.target(list)
            delay(20)
        }
    }
}

/** 排序模式临时用单列，拖动手柄提供无障碍上下移动和置顶。 */
internal fun LazyListScope.orderRows(rows: List<MediaEntry>, list: LazyListState, state: SiteState, drag: FavoriteDrag,
    enabled: Boolean) {
    itemsIndexed(rows, key = { _, row -> row.path }) { index, row ->
        val active = drag.moving == row.path
        // 跨屏拖动时避免起始行被 LazyColumn 回收，从而中断手势。
        val container = LocalPinnableContainer.current
        DisposableEffect(container, active) {
            val handle = if (active) container?.pin() else null
            onDispose { handle?.release() }
        }
        val target = drag.destination == row.path
        val color = MaterialTheme.colorScheme
        Row(Modifier.animateItem().fillMaxWidth().background(when {
            active -> color.primaryContainer
            target -> color.secondaryContainer
            else -> color.surface
        }).heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).semantics {
                customActions = if (!enabled) emptyList() else listOfNotNull(
                    if (index > 0) CustomAccessibilityAction("上移") { state.move(row, -1, rows); true } else null,
                    if (index < rows.lastIndex) CustomAccessibilityAction("下移") { state.move(row, 1, rows); true } else null)
            }.pointerInput(rows, drag, enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(onDragStart = {
                    val current = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.path } ?: return@detectDragGestures
                    drag.moving = row.path
                    drag.pointer = current.offset + current.size / 2f
                    drag.destination = row.path
                }, onDragCancel = drag::reset, onDragEnd = {
                    val to = rows.indexOfFirst { it.path == drag.destination }
                    if (to >= 0) state.move(row, to - index, rows)
                    drag.reset()
                }) { change, distance ->
                    change.consume()
                    drag.pointer += distance.y
                    drag.target(list)
                }
            }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.DragHandle, "拖动排序")
            }
            NameText(row.name, Modifier.weight(1f))
            if (target && !active) Text("移到这里", color = color.primary)
            Glyph(Icons.Rounded.VerticalAlignTop, "置顶", enabled = enabled && index != 0 && drag.moving == null) {
                state.move(row, -index, rows)
            }
        }
        DisposableEffect(drag, row.path) { onDispose { if (drag.moving == row.path) drag.reset() } }
    }
}
