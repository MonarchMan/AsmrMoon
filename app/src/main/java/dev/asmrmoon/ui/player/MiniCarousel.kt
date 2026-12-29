package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/** 距离、宽度和速度统一使用 dp 和 dp/s。回拉或原地抖动均不触发快速切歌。 */
internal fun commitMiniSwipe(distance: Float, width: Float, velocity: Float): Boolean {
    if (width <= 0f || abs(velocity) >= 700f && distance * velocity < 0f) return false
    return abs(distance) / width >= .30f || (abs(distance) >= 18f && abs(velocity) >= 700f)
}

/** 1、手势以开始时的相邻作品为准，实际位移只作用于内容区，播放服务在松手后才接收切换。 */
internal class MiniCarousel(val previous: MediaEntry?, val next: MediaEntry?, private val measured: MutableFloatState) {
    var width by measured
    var offset by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null
    private var submitted = false

    fun dispose() { settling?.cancel() }

    fun neighbor(x: Float) = if (x < 0f) next else previous

    /** 新一轮按下时立即撤销尚未提交的切歌，不等第二次拖动越过触摸阈值。 */
    fun press(scope: CoroutineScope, player: PlayerState) {
        if (settling?.isActive == true && !submitted) finish(scope, false, player)
    }

    /** 按住时保留当前一页。常用距离与手指等速，超过六成宽后连续减速，只有松手动画可以整页滑出。 */
    fun drag(x: Float, density: Float) {
        if (submitted) return
        settling?.cancel()
        val free = width * .6f
        val stretch = width * .2f
        offset = when {
            width <= 0f -> 0f
            neighbor(x) == null -> 12f * density * tanh(x / (72f * density))
            abs(x) <= free -> x
            else -> sign(x) * (free + stretch * tanh((abs(x) - free) / stretch))
        }
    }

    /** 2、松手只提交预览过的路径。控制器回传前保持最后一帧，队列变化或页面销毁时撤销动画。 */
    fun finish(scope: CoroutineScope, commit: Boolean, player: PlayerState) {
        if (submitted) return
        settling?.cancel()
        val target = neighbor(offset)?.takeIf { commit && width > 0f && offset != 0f }
        val forward = offset < 0f
        settling = scope.launch {
            if (target != null) {
                val duration = (180 * (1f - abs(offset) / width)).toInt().coerceIn(70, 180)
                animate(offset, if (forward) -width else width, animationSpec = tween(duration, easing = LinearOutSlowInEasing)) { x, _ ->
                    offset = x
                }
                submitted = true
                if (forward) player.next(target.path) else player.previous(target.path)
                // 正常切歌会替换整个手势状态。若服务未接受请求，恢复原封面。
                delay(800)
                submitted = false
            }
            animate(offset, 0f, animationSpec = spring(dampingRatio = .88f, stiffness = 480f)) { x, _ -> offset = x }
        }
    }
}

/** 当前作品或任一相邻目标变化时丢弃旧手势，不对加载进度变化作出反应。 */
@Composable
internal fun rememberMiniCarousel(shell: Shell, item: MediaEntry): MiniCarousel {
    val state = shell.playback
    val previous = state.previousPlayed ?: state.queue.getOrNull(state.previous)
    val next = state.queue.getOrNull(state.next)
    // 连续切歌时布局宽度可能不变，Compose 不再回报相同尺寸。测量结果由布局持有，独立于曲目。
    val measured = remember { mutableFloatStateOf(0f) }
    val carousel = remember(item.path, previous, next, shell.device) {
        MiniCarousel(previous?.let(shell::resolve), next?.let(shell::resolve), measured)
    }
    DisposableEffect(carousel) { onDispose { carousel.dispose() } }
    return carousel
}

/** 整条均可起滑。方向在越过系统触摸阈值时锁定，纵向上划继续展开播放器。 */
@Composable
internal fun Modifier.miniGesture(carousel: MiniCarousel, shell: Shell): Modifier {
    val scope = rememberCoroutineScope()
    val player = shell.vm.player
    return semantics {
        customActions = buildList {
            carousel.previous?.let { add(CustomAccessibilityAction("上一首") { player.previous(it.path); true }) }
            carousel.next?.let { add(CustomAccessibilityAction("下一首") { player.next(it.path); true }) }
        }
    }.pointerInput(carousel) {
        val tracker = VelocityTracker()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            carousel.press(scope, player)
            // 1、越过阈值前让按钮正常接收点击。方向只锁定一次，位移从按下处计算。
            val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                ?: return@awaitEachGesture
            var distance = start.position - down.position
            val horizontal = abs(distance.x) > abs(distance.y)
            tracker.resetTracking()
            tracker.addPosition(down.uptimeMillis, down.position)
            var lastSample = start.uptimeMillis
            tracker.addPosition(lastSample, start.position)
            if (horizontal) carousel.drag(distance.x, density)
            val released = drag(start.id) { change ->
                distance += change.position - change.previousPosition
                change.consume()
                if (horizontal) {
                    lastSample = change.uptimeMillis
                    tracker.addPosition(lastSample, change.position)
                    carousel.drag(distance.x, density)
                }
            }
            // 2、只在正常抬手时看最终距离与速度。长按停住后忽略旧速度，系统取消时一律回弹。
            if (horizontal) {
                val velocity = if (SystemClock.uptimeMillis() - lastSample > 80) 0f else tracker.calculateVelocity().x
                val commit = released && commitMiniSwipe(distance.x / density, carousel.width / density, velocity / density)
                carousel.finish(scope, commit, player)
            } else if (released && distance.y < -36.dp.toPx()) shell.ui.expanded = true
        }
    }
}

/** 提前准备相邻封面，只读缓存。预览不占热区、不参与读屏，也不注册播放器展开动画的封面锚点。 */
@Composable
internal fun MiniPages(shell: Shell, item: MediaEntry, compact: Boolean, carousel: MiniCarousel, modifier: Modifier) {
    val press = rememberPress(item.path)
    Box(modifier.clipToBounds().onSizeChanged { carousel.width = it.width.toFloat() }
        .pressClick(press) { shell.ui.expanded = true }, contentAlignment = Alignment.CenterStart) {
        @Composable
        fun page(track: MediaEntry, direction: Int) {
            val active = direction == 0
            val bounds = if (active) Modifier.fillMaxWidth() else Modifier.matchParentSize().clearAndSetSemantics { }
            Row(bounds.graphicsLayer { translationX = carousel.offset + direction * size.width }
                .padding(vertical = if (compact) 5.dp else 9.dp).padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val size = Modifier.size(if (compact) 40.dp else 44.dp)
                MoonArt(track.takeUnless { it.kind == MediaType.AUDIO && it.device == null },
                    if (active) size.coverAnchor(mini = true).artworkPress(press) else size,
                    cachedOnly = !active || shell.vm.player.localOnly(track.path))
                Column(Modifier.weight(1f)) {
                    NameText(track.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, previewOnHold = active)
                    Label(shell.playback.error?.takeIf { active } ?: track.device?.artist ?: authorOf(track)?.name ?: "展开播放器")
                }
            }
        }
        page(item, 0)
        carousel.previous?.let { page(it, -1) }
        carousel.next?.let { page(it, 1) }
    }
}
