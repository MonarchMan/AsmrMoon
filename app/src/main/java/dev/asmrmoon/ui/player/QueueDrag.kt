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
internal class QueueDrag(private val list: LazyListState, private val queue: List<String>, private val current: String?) {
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
        from = queue.indexOf(path)
        to = from
    }

    /** 2、经过相邻行时腾出目标位置，防止首行换位触发列表自动锚定。 */
    fun moveBy(delta: Float) {
        if (active == null) return
        center += delta
        // 上方还有历史、当前作品和标题。只在待播行中命中目标，拖动浮层也不能越过分界。
        val rows = list.layoutInfo.visibleItemsInfo.filter { it.key in queue }
        val first = rows.firstOrNull() ?: return
        if (first.key == preview.first()) center = center.coerceAtLeast(first.offset + first.size / 2f)
        val target = rows.minByOrNull {
            abs(it.offset + it.size / 2f - center)
        }?.let { preview.indexOf(it.key) } ?: return
        if (target == to || target !in preview.indices) return
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        preview = preview.toMutableList().apply { add(target, removeAt(to)) }
        to = target
    }

    /** 被拖动作品跟随手指移动，其他行使用列表换位动效。 */
    fun Modifier.floating(path: String) = zIndex(1f).graphicsLayer {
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
                center < zone && list.layoutInfo.visibleItemsInfo.none { it.key == preview.first() && it.offset >= 0 } -> center - zone
                center > height - zone -> center - height + zone
                else -> 0f
            }.coerceIn(-zone, zone)
            val seconds = (now - last).coerceAtMost(40_000_000L) / 1_000_000_000f
            last = now
            if (distance != 0f && list.scrollBy(distance * 12 * seconds) != 0f) moveBy(0f)
        }
    }

    /** 3、用拖动前的作品标识定位。播放过程中切歌或替换队列时不误移新条目。 */
    fun commit(player: PlayerState, start: Int, end: Int) {
        if (start in queue.indices && end in queue.indices && start != end)
            player.move(current, queue[start], queue[end], end > start)
    }

    fun finish(player: PlayerState? = null) {
        if (active != null && player != null) commit(player, from, to)
        active = null
        preview = queue
    }
}

/** 轻扫交给列表，长按后拖整行。读屏操作与拖拽共用同一调序命令。 */
@Composable
internal fun Modifier.queueReorder(drag: QueueDrag, path: String, index: Int, player: PlayerState): Modifier {
    if (drag.preview.size < 2) return this
    val moving = drag.active == path
    val container = LocalPinnableContainer.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    DisposableEffect(container, moving) {
        val pin = if (moving) container?.pin() else null
        onDispose { pin?.release() }
    }
    return pointerInput(drag, path) {
        detectDragGesturesAfterLongPress(onDragStart = {
            drag.start(path)
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }, onDragCancel = { drag.finish() }, onDragEnd = { drag.finish(player) }) { change, distance ->
            change.consume()
            drag.moveBy(distance.y)
        }
    }.semantics {
        customActions = buildList {
            if (index > 0) add(CustomAccessibilityAction("上移") { drag.commit(player, index, index - 1); true })
            if (index < drag.preview.lastIndex) add(CustomAccessibilityAction("下移") { drag.commit(player, index, index + 1); true })
        }
    }
}

/** 队列替换或面板收起时自动停止边缘滚动。 */
@Composable
internal fun rememberQueueDrag(list: LazyListState, queue: List<String>, current: String?): QueueDrag {
    val drag = remember(list, queue, current) { QueueDrag(list, queue, current) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(drag, drag.active, edge) { if (drag.active != null) drag.followEdge(edge) }
    return drag
}
