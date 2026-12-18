package dev.asmrmoon.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import dev.asmrmoon.data.cache.CacheGroup
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.navigation.MoonViewModel
import kotlinx.coroutines.*

@Composable
internal fun CachePanel(vm: MoonViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf<Map<CacheGroup, Long>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    suspend fun refresh() { usage = vm.cacheBytes() }
    LaunchedEffect(Unit) {
        try { refresh() } catch (e: Exception) { ensureActive(); result = "无法读取缓存大小" }
    }
    fun clear(group: CacheGroup?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                vm.clearCache(group)
                refresh()
                result = (group?.title ?: "全部缓存") + "已清理"
            } catch (e: Exception) { ensureActive(); result = "清理失败，请重试" }
            finally { busy = false }
        }
    }
    Text(usage?.values?.sum()?.let { Formatter.formatFileSize(context, it) } ?: "正在计算",
        style = MaterialTheme.typography.headlineMedium)
    for (group in CacheGroup.entries) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(group.title, Modifier.weight(1f))
            Label(usage?.get(group)?.let { Formatter.formatFileSize(context, it) } ?: "—")
            TextButton({ clear(group) }, enabled = usage != null && !busy) { Text("清理") }
        }
    }
    Label("播放缓存上限 512 MB。清理后保留下载、账号、收藏、播放历史和断点。", Modifier.padding(vertical = 12.dp), 3)
    if (result.isNotBlank()) Text(result)
    Button({ clear(null) }, enabled = !busy) { Text(if (busy) "清理中" else "清理全部缓存") }
}
