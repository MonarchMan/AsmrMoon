package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.pageLight
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.navigation.Shell

@Composable
internal fun PageList(shell: Shell, title: String, back: Boolean = false,
                     actions: @Composable RowScope.() -> Unit = {},
                     list: LazyListState = rememberLazyListState(),
                     refreshing: Boolean = false, refresh: (() -> Unit)? = null,
                     showHeader: Boolean = true, light: PageLight? = null, onBack: () -> Unit = shell::back,
                     content: LazyListScope.() -> Unit) {
    val compact = !back && compactHeader(list).value
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    Column(Modifier.fillMaxSize().then(if (light != null) Modifier.pageLight(light, list) else Modifier)
        .padding(horizontal = if (back) 0.dp else 19.dp)) {
        if (showHeader && !compactSearch(shell.ui.searchFocused)) Header(title, if (back) onBack else null, compact = compact, actions = actions)
        val body: @Composable () -> Unit = {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp), content = content)
        }
        Box(Modifier.padding(horizontal = if (back) 16.dp else 0.dp)) {
            if (refresh == null) body() else RefreshArea(refreshing, refresh, body)
        }
    }
}

/** 一级标题收起后列表会多出 20 dp。两条边界之间保留原状态，避免滑到底时偏移回落又触发展开。 */
internal class HeaderThresholds(density: Density) {
    private val collapse = with(density) { 48.dp.roundToPx() }
    private val expand = with(density) { 12.dp.roundToPx() }

    /** 首项离屏时保持紧凑。返回 null 表示仅靠当前位置无法决定，沿用上次跨过的边界。 */
    fun target(index: Int, offsetPx: Int): Boolean? = when {
        index > 0 || offsetPx >= collapse -> true
        offsetPx <= expand -> false
        else -> null
    }
}

/** 标题和列表一起保存。离开页面再返回时，即使滚动位置在两条边界之间也不会跳回大标题。 */
@Composable
internal fun compactHeader(list: LazyListState, collapsible: Boolean = true): State<Boolean> {
    val density = LocalDensity.current
    val thresholds = remember(density) { HeaderThresholds(density) }
    fun target() = thresholds.target(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    // 二级作者页只切换标题文字，高度固定，沿用原来的 48 dp 单边界。
    if (!collapsible) return remember(list, thresholds) { derivedStateOf { target() == true } }
    val compact = rememberSaveable(list) { mutableStateOf(target() == true) }
    LaunchedEffect(list, thresholds) {
        snapshotFlow { target() }.collect { next -> if (next != null) compact.value = next }
    }
    return compact
}
