package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.theme.colors

/** 首次请求和手动刷新共用顶部指示条，独立于滚动位置和下拉手势的初始偏移。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshArea(busy: Boolean, refresh: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(busy, { if (!busy) refresh() }, Modifier.fillMaxSize(), state = state, indicator = {
        if (busy) LinearProgressIndicator(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp)
                .semantics { contentDescription = "正在刷新" },
            color = colors.primary, trackColor = colors.primary.copy(alpha = .1f)
        ) else if (!state.isAnimating) PullToRefreshDefaults.Indicator(state = state, isRefreshing = false,
            modifier = Modifier.align(Alignment.TopCenter))
    }) { content() }
}

@Composable
internal fun RetryHint(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
        Text(message, color = colors.error)
        Label("下拉重试", Modifier.padding(top = 6.dp))
    }
}
