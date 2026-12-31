package dev.asmrmoon.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.asmrmoon.ui.theme.colors
import kotlin.math.abs

/** 仅在本次拖动的稳定键范围内移动。队列的前序和当前项不参与拖动。 */
internal class ListReorder(private val list: LazyListState) {
    private var original = emptyList<String>()
    private var preview by mutableStateOf<List<String>?>(null)
    var active by mutableStateOf<String?>(null)
        private set
    var floating by mutableStateOf<String?>(null)
        private set
    private var center by mutableFloatStateOf(0f)
    private var lift by mutableFloatStateOf(0f)
    private var to = -1
    val busy get() = preview != null || floating != null
    val pending get() = active == null && preview != null

    /** 1、预览期间保留新位置。切歌、筛选或外部增删使原快照失效时，立即采用来源顺序。 */
    fun order(source: List<String>) = preview?.takeIf { source == original } ?: source

    fun sync(source: List<String>) {
        if (preview == null || source == original) return
        if (source != preview || active != null) floating = null
        preview = null
        active = null
    }

    fun start(source: List<String>, key: String) {
        if (busy || key !in source) return
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        original = source
        preview = source
        active = key
        floating = key
        lift = 1f
        center = row.offset + row.size / 2f
        to = source.indexOf(key)
    }

    /** 2、只让相邻行换位。固定当前滚动锚点，防止首行被移走时列表一起跳动。 */
    fun moveBy(delta: Float) {
        if (active == null) return
        val order = preview ?: return
        center += delta
        val rows = list.layoutInfo.visibleItemsInfo.filter { it.key in order }
        val first = rows.firstOrNull() ?: return
        val last = rows.last()
        if (first.key == order.first()) center = center.coerceAtLeast(first.offset + first.size / 2f)
        if (last.key == order.last()) center = center.coerceAtMost(last.offset + last.size / 2f)
        val target = rows.minByOrNull { abs(it.offset + it.size / 2f - center) }
            ?.let { order.indexOf(it.key) } ?: return
        if (target == to || target !in order.indices) return
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        preview = order.toMutableList().apply { add(target, removeAt(to)) }
        to = target
    }

    /** 3、松手只提交一次，直到来源确认才释放预览。失败和取消均返回真实顺序。 */
    fun finish(commit: ((String, String) -> Unit)? = null) {
        val key = active ?: return
        active = null
        if (commit == null || original[to] == key) preview = null else commit(key, original[to])
    }

    fun reject() {
        if (pending) preview = null
    }

    /** 4、从手指最后的位置收敛到实际行中心。落位前保持同一个图层，不重新触发进场动画。 */
    suspend fun settle() {
        animate(1f, 0f, animationSpec = tween(150)) { value, _ -> lift = value }
        floating = null
    }

    fun Modifier.layer(key: String) = zIndex(1f).graphicsLayer {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        translationY = if (row == null) 0f else (center - row.size / 2f - row.offset) * lift
        shadowElevation = 5.dp.toPx() * lift
        shape = RoundedCornerShape(14.dp)
    }

    /** 边缘滚动按帧间隔计算，手指停留时也能连续跨屏。 */
    suspend fun followEdge(edge: Float) {
        var last = withFrameNanos { it }
        while (active != null) {
            val now = withFrameNanos { it }
            val layout = list.layoutInfo
            val height = layout.viewportEndOffset
            val zone = minOf(edge, height / 3f)
            val distance = when {
                center < zone && layout.visibleItemsInfo.none { it.key == preview?.firstOrNull() && it.offset >= 0 } -> center - zone
                center > height - zone -> center - height + zone
                else -> 0f
            }.coerceIn(-zone, zone)
            val seconds = (now - last).coerceAtMost(40_000_000L) / 1_000_000_000f
            last = now
            if (distance != 0f && list.scrollBy(distance * 12 * seconds) != 0f) moveBy(0f)
        }
    }
}

/** 回执和落位动画相互独立。未收到回执时回到真实列表，避免失联的播放服务锁住操作。 */
@Composable
internal fun rememberListReorder(list: LazyListState, source: List<String>, scope: Any? = null): ListReorder {
    val drag = remember(list, scope) { ListReorder(list) }
    SideEffect { drag.sync(source) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(drag, drag.active, edge) { if (drag.active != null) drag.followEdge(edge) }
    LaunchedEffect(drag, drag.active, drag.floating) {
        if (drag.active == null && drag.floating != null) drag.settle()
    }
    LaunchedEffect(drag, drag.pending) {
        if (drag.pending) {
            kotlinx.coroutines.delay(15_000)
            drag.reject()
        }
    }
    return drag
}

/** 悬浮项在跨屏时保持组合。其余条目只做位移，不淡入淡出。 */
@Composable
internal fun Modifier.reorderMotion(scope: LazyItemScope, drag: ListReorder, key: String): Modifier {
    val moving = drag.floating == key
    val container = LocalPinnableContainer.current
    DisposableEffect(container, moving) {
        val pin = if (moving) container?.pin() else null
        onDispose { pin?.release() }
    }
    return if (moving) with(drag) { layer(key) }.background(colors.surfaceVariant, RoundedCornerShape(14.dp))
    else with(scope) { animateItem(fadeInSpec = null, placementSpec = tween(160), fadeOutSpec = null) }
}

/** 队列长按整行，歌单长按更多，站点排序模式直接拖手柄。读屏移动共用提交逻辑。 */
@Composable
internal fun Modifier.reorderHandle(drag: ListReorder, key: String, source: List<String>,
    longPress: Boolean = true, commit: (String, String) -> Unit): Modifier {
    if (source.size < 2) return this
    val haptic = LocalHapticFeedback.current
    val latest by rememberUpdatedState(commit)
    return pointerInput(drag, key, source, longPress) {
        val start: (androidx.compose.ui.geometry.Offset) -> Unit = {
            drag.start(source, key)
            if (drag.active == key) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        val end = { if (drag.active == key) drag.finish(latest) }
        val cancel = { if (drag.active == key) drag.finish() }
        val move: (androidx.compose.ui.input.pointer.PointerInputChange, androidx.compose.ui.geometry.Offset) -> Unit = { change, delta ->
            change.consume()
            if (drag.active == key) drag.moveBy(delta.y)
        }
        if (longPress) detectDragGesturesAfterLongPress(start, end, cancel, move)
        else detectDragGestures(start, end, cancel, move)
    }.semantics {
        val index = source.indexOf(key)
        customActions = buildList {
            if (index > 0) add(CustomAccessibilityAction("上移") { latest(key, source[index - 1]); true })
            if (index in 0 until source.lastIndex) add(CustomAccessibilityAction("下移") { latest(key, source[index + 1]); true })
        }
    }
}
