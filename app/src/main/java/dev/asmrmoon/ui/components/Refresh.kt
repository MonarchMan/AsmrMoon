package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.theme.colors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshArea(busy: Boolean, refresh: () -> Unit, content: @Composable () -> Unit) {
    PullToRefreshBox(busy, refresh, Modifier.fillMaxSize()) { content() }
}

@Composable
internal fun RetryHint(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
        Text(message, color = colors.error)
        Label("下拉重试", Modifier.padding(top = 6.dp))
    }
}
