package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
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

/** 以换列前的资源序号为锚点，页头和网格后的附件、加载提示都不参与折算。 */
internal fun gridAnchorRow(index: Int, oldColumns: Int, columns: Int, headers: Int, count: Int): Int? {
    if (oldColumns <= 0 || columns <= 0 || oldColumns == columns || index < headers) return null
    val offset = (index - headers) * oldColumns
    return if (offset in 0 until count) headers + offset / columns else null
}

/** 在新网格测量前调整首行，避免 LazyColumn 已按稳定键找回原资源后再次换算行号。 */
@Composable
internal fun RememberGridAnchor(list: LazyListState, columns: Int, headerCount: Int, count: Int) {
    var previous by rememberSaveable { mutableIntStateOf(0) }
    if (count > 0 && previous != columns) {
        SideEffect {
            val first = list.firstVisibleItemIndex
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }
            // 上一行有时只剩下少量底边，在下一行已经可见时优先保留整行作品。
            val nextVisible = row != null && list.firstVisibleItemScrollOffset > row.size * .75f &&
                list.layoutInfo.visibleItemsInfo.any { it.index == first + 1 }
            val index = if (nextVisible && first >= headerCount) first + 1 else first
            val target = gridAnchorRow(index, previous, columns, headerCount, count)
                ?: gridAnchorRow(first, previous, columns, headerCount, count)
            if (target != null) list.requestScrollToItem(target)
            previous = columns
        }
    }
}

/** 选择模式下整项作为复选框，禁用独立播放、导航或菜单入口。 */
internal class ResourceSelection(val checked: Set<String>, val allowed: Set<String>,
    private val progress: State<Float>, val toggle: (String) -> Unit) {
    @Composable
    fun Modifier.target(path: String, source: MutableInteractionSource?): Modifier = toggleable(
        interactionSource = source, indication = if (source == null) LocalIndication.current else null,
        value = path in checked, enabled = path in allowed, role = Role.Checkbox, onValueChange = { toggle(path) })

    @Composable
    fun Mark(path: String, modifier: Modifier = Modifier) {
        // 全屏共享一次入场进度，滚动进来的条目不重复播放。
        Checkbox(checked = path in checked, onCheckedChange = null, enabled = path in allowed,
            modifier = Modifier.graphicsLayer {
                val fraction = progress.value
                alpha = fraction
                val bounce = if (path in checked) .14f * kotlin.math.sin(Math.PI.toFloat() * fraction) else 0f
                scaleX = .8f + .2f * fraction + bounce
                scaleY = scaleX
            }.then(modifier))
    }
}

private const val SELECTION_HOLD_MS = 1_000L

/** 只延长进入多选的触摸手势。列表保留原生反馈，网格与作者名自行绘制按压状态。 */
@Composable
internal fun Modifier.selectionClick(path: String, select: () -> Unit, open: () -> Unit, role: Role? = null,
    source: MutableInteractionSource? = null): Modifier {
    val haptics = LocalHapticFeedback.current
    val selectLatest by rememberUpdatedState(select)
    val click = if (source == null) clickable(role = role, onClick = open)
        else pressClick(source, role = role, onClick = open)
    return click.semantics {
        onLongClick("选中并多选") { selectLatest(); true }
    }.pointerInput(path) {
        awaitEachGesture {
            // 1、由内层先观察按下。收藏、更多等子按钮已接管的触摸不会启动行级计时。
            val down = awaitFirstDown()
            val ended = withTimeoutOrNull(SELECTION_HOLD_MS) {
                val up = waitForUpOrCancellation()
                // 2、滚动或移出条目时终止等待。已按过系统长按阈值再松手，避免误触播放或跳转。
                if (up != null && up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                    up.consume()
                }
                true
            }
            if (ended == null) {
                // 3、到时立即选中，不等松手。即使条目无权限、界面没有切换，也不把松手交给点击。
                selectLatest()
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}

/** 配置选择回调的页面共用长按首选。多选中整项只切换勾选，避免松手后误播放。 */
@Composable
internal fun Modifier.resourceTarget(path: String, selection: ResourceSelection?,
    select: (() -> Unit)?, open: () -> Unit, source: MutableInteractionSource? = null): Modifier = when {
    selection != null -> with(selection) { target(path, source) }
    select != null -> selectionClick(path, select, open, source = source)
    source != null -> pressClick(source, onClick = open)
    else -> clickable(onClick = open)
}

/** 浏览、搜索与资料库共用长按多选，可用 subtitleContent 在列表和网格中绘制独立的副标题操作。 */
internal fun LazyListScope.resources(
    rows: List<MediaEntry>, shell: Shell, columns: Int, cloud: Boolean = false, showAuthor: Boolean = true,
    grouped: Boolean = false, selection: ResourceSelection? = null, onSelect: ((MediaEntry) -> Unit)? = null,
    rowModifier: Modifier = Modifier, groups: ResourceGroups? = null, highlight: String? = null,
    subtitleContent: (@Composable (MediaEntry) -> Unit)? = null,
    subtitle: (MediaEntry) -> String? = { null },
) {
    if (columns == 1) {
        itemsIndexed(rows, key = { _, row -> row.path }) { index, row ->
            val motion = if (cloud) Modifier.animateItem() else Modifier
            TrackRow(row, shell, rows, rowModifier.then(motion).directoryHighlight(row.path == highlight), subtitle(row), cloud, showAuthor, groupIndex = index.takeIf { grouped },
                selection = selection, select = onSelect?.let { start -> { start(row) } }, groups = groups,
                subtitleContent = subtitleContent)
        }
        return
    }
    items((rows.size + columns - 1) / columns, key = { rows[it * columns].path }) { line ->
        val offline by shell.vm.offline.collectAsStateWithLifecycle()
        val motion = if (cloud) Modifier.animateItem() else Modifier
        Row(rowModifier.then(motion).fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(columns) { column ->
                val entry = rows.getOrNull(line * columns + column)
                if (entry == null) Spacer(Modifier.weight(1f)) else {
                    val anchor = remember(entry.path) { Any() }
                    val folder = entry.kind == MediaType.FOLDER
                    val author = folder && authorOf(entry)?.path == entry.path
                    val open = resourceOpen(entry, shell, rows, cloud, groups)
                    val select = onSelect?.let { start -> { start(entry) } }
                    val active = selection?.checked?.contains(entry.path) ?: (entry.path == shell.playback.path)
                    val press = rememberPress(entry.path)
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .directoryHighlight(entry.path == highlight)
                        .then(if (active) Modifier.background(selectedSurface()) else Modifier)
                        .resourceTarget(entry.path, selection, select, open, press),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val art = if (author) Modifier.widthIn(max = 68.dp) else Modifier
                        Box(art.fillMaxWidth().aspectRatio(1f)) {
                            // 封面和整格共用一份反馈。长按菜单与选择勾仍有各自的触控范围。
                            val menu = if (selection == null && select == null)
                                Modifier.combinedClickable(interactionSource = press, indication = null,
                                    onClick = open, onLongClickLabel = "更多操作",
                                    onLongClick = { shell.ui.actions = anchor }) else Modifier
                            MoonArt(entry, Modifier.matchParentSize().then(menu)
                                .artworkPress(press, if (author) CircleShape else RoundedCornerShape(12.dp)), author)
                            if (selection != null) selection.Mark(entry.path, Modifier.align(Alignment.TopEnd)
                                .padding(3.dp).background(colors.surface.copy(alpha = .94f), RoundedCornerShape(7.dp)).padding(2.dp))
                            else if (!author || select == null || LocalLibrarySection.current != null) Box(Modifier.align(Alignment.TopEnd)) {
                                ResourceMenu(shell, entry, rows, cloud, anchor = anchor,
                                    onSelect = select,
                                    placement = if (author && select == null) MenuPlacement.LONG_PRESS else MenuPlacement.CORNER)
                            }
                        }
                        val caption = if (subtitleContent == null)
                            (groups?.label(entry) ?: subtitle(entry))?.takeIf { it.isNotBlank() } else null
                        val downloaded = entry.path in offline
                        Spacer(Modifier.height(5.dp))
                        DownloadLabel(downloaded && caption == null) {
                            NameText(entry.title, fontSize = 13.sp, lineHeight = 18.sp,
                                previewOnHold = selection != null || select == null,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = if (active) colors.primary else colors.onSurface)
                        }
                        if (subtitleContent != null) subtitleContent(entry)
                        else if (caption != null) DownloadLabel(downloaded) { Label(caption) }
                        ResourceMeta(entry, shell, previewOnHold = selection != null || select == null)
                    }
                }
            }
        }
    }
}
