package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.RememberGridAnchor
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.columnsFor
import dev.asmrmoon.ui.components.resources
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.media

@Composable
internal fun LibraryScreen(shell: Shell, type: String, favorites: List<MediaEntry>) {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val history by vm.library.recent.collectAsStateWithLifecycle()
    val site by vm.library.site.list.collectAsStateWithLifecycle()
    val localHistory = remember(history) { history.mapNotNull(::media) }
    var online by rememberSaveable { mutableStateOf(type == "site") }
    var confirm by remember { mutableStateOf(false) }
    val cloud = online && user != null
    val rows = when { type == "history" -> localHistory; cloud -> site.entries; online -> emptyList(); else -> favorites }
    LaunchedEffect(cloud, user) { if (cloud) vm.library.site.enter() }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空本机播放历史？") },
        text = { Text("仅移除本机播放记录，保留收藏和断点。") },
        confirmButton = { TextButton({ vm.library.clearRecent(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    val list = rememberLazyListState()
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val width = with(LocalDensity.current) { window.width.toDp().value.toInt() }.coerceAtMost(760) - 32
    val columns = columnsFor(shell, rows, width)
    RememberGridAnchor(list, columns, if (type == "history") 0 else 1, rows.size)
    PageList(shell, if (type == "history") "播放历史" else "我的收藏", true, {
        if (type == "history" && rows.isNotEmpty()) TextButton({ confirm = true }) { Text("清空") }
    }, list = list, refreshing = cloud && site.loading, refresh = if (cloud) ({ vm.library.site.load(true) }) else null) {
        if (type != "history") item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(!online, { online = false }, { Text("本地收藏") })
                FilterChip(online, { if (user == null) shell.account(true) else online = true }, { Text("站点收藏") })
                if (cloud) TextButton({ shell.ui.libraryPanel = "收藏作者" }) {
                    Text(vm.library.site.author ?: "筛选作者", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        resources(rows, shell, columns, cloud) { row ->
            if (type == "history") listOfNotNull(authorOf(row)?.name,
                vm.library.resumeAt(row.path).takeIf { it > 0 }?.let { "已听 " + clock(it) }).joinToString(" · ") else null
        }
        item {
            when {
                online && user == null -> TextButton({ shell.account() }) { Text("登录查看站点收藏") }
                cloud && site.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                cloud && site.error != null -> RetryHint(site.error.orEmpty())
                cloud && site.cursor != null -> TextButton({ vm.library.site.load() }) { Text("加载更多") }
                rows.isEmpty() -> Label(if (type == "history") "暂无播放历史" else "暂无收藏")
            }
        }
    }
}
