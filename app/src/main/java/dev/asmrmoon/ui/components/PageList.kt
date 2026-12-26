package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.pageLight
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.navigation.Shell

@Composable
internal fun PageList(shell: Shell, title: String, back: Boolean = false,
                     actions: @Composable RowScope.() -> Unit = {},
                     list: LazyListState = rememberLazyListState(),
                     refreshing: Boolean = false, refresh: (() -> Unit)? = null,
                     light: PageLight? = null, onBack: () -> Unit = shell::back,
                     content: LazyListScope.() -> Unit) {
    val compact by compactHeader(list)
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    Column(Modifier.fillMaxSize().then(if (light != null) Modifier.pageLight(light, list) else Modifier)
        .padding(horizontal = if (back) 16.dp else 19.dp)) {
        if (!compactSearch(shell.ui.searchFocused)) Header(title, if (back) onBack else null, compact, actions)
        val body: @Composable () -> Unit = {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp), content = content)
        }
        if (refresh == null) body() else RefreshArea(refreshing, refresh, body)
    }
}

/** 所有一级标题按相同的实际滚动距离收起，适配不同屏幕密度。 */
@Composable
internal fun compactHeader(list: LazyListState): State<Boolean> {
    val threshold = with(LocalDensity.current) { 48.dp.roundToPx() }
    return remember(list, threshold) {
        derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset >= threshold }
    }
}
