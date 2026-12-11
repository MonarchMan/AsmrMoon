package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.navigation.Shell

@Composable
internal fun PageList(shell: Shell, title: String, back: Boolean = false,
                     actions: @Composable RowScope.() -> Unit = {},
                     list: LazyListState = rememberLazyListState(),
                     refreshing: Boolean = false, refresh: (() -> Unit)? = null,
                     content: LazyListScope.() -> Unit) {
    val compact by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 90 } }
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Header(title, if (back) shell::back else null, compact, actions)
        val body: @Composable () -> Unit = {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp), content = content)
        }
        if (refresh == null) body() else RefreshArea(refreshing, refresh, body)
    }
}
