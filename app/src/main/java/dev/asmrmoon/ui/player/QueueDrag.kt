package dev.asmrmoon.ui.player

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.semantics.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs

/** 只预览本次移动。外部队列发生变化时丢弃预览，松手后才向播放服务提交一次。 */
internal class QueueDrag(private val list: LazyListState, private val queue: List<String>) {
    var active by mutableStateOf<String?>(null)
        private set
    var preview by mutableStateOf(queue)
        private set
    private var center by mutableFloatStateOf(0f)
    private var from = -1
    private var to = -1

    /** 1、始终使用列表坐标，忽略手指在条目上的初始偏移。 */
    fun start(path: String) {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == path } ?: return
        active = path
        center = row.offset + row.size / 2f
        from = row.index
        to = from
    }

    /** 2、经过相邻行时腾出目标位置，防止首行换位触发列表自动锚定。 */
    fun moveBy(delta: Float) {
        if (active == null) return
        center += delta
        val target = list.layoutInfo.visibleItemsInfo.minByOrNull {
            abs(it.offset + it.size / 2f - center)
        }?.index ?: return
        if (target == to || target !in preview.indices) return
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        preview = preview.toMutableList().apply { add(target, removeAt(to)) }
        to = target
    }

    /** 被拖动作品跟随手指移动，其他行使用列表换位动效。 */
    fun floating(path: String) = Modifier.zIndex(1f).graphicsLayer {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == path }
        translationY = if (row == null) 0f else center - row.size / 2f - row.offset
    }

    /** 靠近边缘时按帧时间滚动，滚动速度随距离渐变，高刷新率下保持相同速度。 */
    suspend fun followEdge(edge: Float) {
        var last = withFrameNanos { it }
        while (active != null) {
            val now = withFrameNanos { it }
            val height = list.layoutInfo.viewportEndOffset
            val zone = minOf(edge, height / 3f)
            val distance = when {
                center < zone -> center - zone
                center > height - zone -> center - height + zone
                else -> 0f
            }.coerceIn(-zone, zone)
            val seconds = (now - last).coerceAtMost(40_000_000L) / 1_000_000_000f
            last = now
            if (distance != 0f && list.scrollBy(distance * 12 * seconds) != 0f) moveBy(0f)
        }
    }

    /** 3、取消只回滚本地预览，完成时使用拖动前的下标提交。 */
    fun finish(player: PlayerState? = null) {
        if (active != null && from != to) player?.move(from, to)
        active = null
        preview = queue
    }
}

/** 轻扫交给列表，长按后拖整行。读屏操作与拖拽共用同一调序命令。 */
@Composable
internal fun queueReorder(drag: QueueDrag, path: String, index: Int, player: PlayerState): Modifier {
    if (drag.preview.size < 2) return Modifier
    val moving = drag.active == path
    val container = LocalPinnableContainer.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    DisposableEffect(container, moving) {
        val pin = if (moving) container?.pin() else null
        onDispose { pin?.release() }
    }
    return Modifier.pointerInput(drag, path) {
        detectDragGesturesAfterLongPress(onDragStart = {
            drag.start(path)
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }, onDragCancel = { drag.finish() }, onDragEnd = { drag.finish(player) }) { change, distance ->
            change.consume()
            drag.moveBy(distance.y)
        }
    }.semantics {
        customActions = buildList {
            if (index > 0) add(CustomAccessibilityAction("上移") { player.move(index, index - 1); true })
            if (index < drag.preview.lastIndex) add(CustomAccessibilityAction("下移") { player.move(index, index + 1); true })
        }
    }
}

/** 队列替换或面板收起时自动停止边缘滚动。 */
@Composable
internal fun rememberQueueDrag(list: LazyListState, queue: List<String>): QueueDrag {
    val drag = remember(list, queue) { QueueDrag(list, queue) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(drag, drag.active, edge) { if (drag.active != null) drag.followEdge(edge) }
    return drag
}
