package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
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
import kotlin.math.tanh

/** 距离、宽度和速度统一使用 dp 和 dp/s。回拉或原地抖动均不触发快速切歌。 */
internal fun commitMiniSwipe(distance: Float, width: Float, velocity: Float): Boolean =
    width > 0f && (abs(distance) / width >= .30f ||
        (abs(distance) >= 18f && abs(velocity) >= 700f && distance * velocity > 0f))

/** 1、手势以开始时的相邻作品为准，实际位移只作用于内容区，播放服务在松手后才接收切换。 */
internal class MiniCarousel(val previous: MediaEntry?, val next: MediaEntry?, private val measured: MutableFloatState) {
    var width by measured
    var offset by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null
    private var submitted = false

    fun dispose() { settling?.cancel() }

    fun neighbor(x: Float) = if (x < 0f) next else previous

    fun drag(x: Float, density: Float) {
        if (submitted) return
        settling?.cancel()
        offset = if (neighbor(x) != null) x.coerceIn(-width, width)
            else 12f * density * tanh(x / (72f * density))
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
        var lastSample = 0L
        var distance = Offset.Zero
        var horizontal: Boolean? = null
        detectDragGestures(onDragStart = {
            tracker.resetTracking()
            horizontal = null
            distance = Offset.Zero
        }, onDragCancel = { carousel.finish(scope, false, player) }, onDragEnd = {
            if (horizontal == true) {
                val velocity = if (SystemClock.uptimeMillis() - lastSample > 80) 0f else tracker.calculateVelocity().x
                carousel.finish(scope, commitMiniSwipe(distance.x / density, carousel.width / density, velocity / density), player)
            } else if (distance.y < -36.dp.toPx()) shell.ui.expanded = true
        }) { change, delta ->
            if (horizontal == null && delta != Offset.Zero) horizontal = abs(delta.x) > abs(delta.y)
            change.consume()
            distance += delta
            if (horizontal == true) {
                lastSample = change.uptimeMillis
                tracker.addPosition(lastSample, change.position)
                carousel.drag(distance.x, density)
            }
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
