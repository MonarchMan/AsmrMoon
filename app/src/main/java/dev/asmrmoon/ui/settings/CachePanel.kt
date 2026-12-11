package dev.asmrmoon.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.navigation.MoonViewModel
import kotlinx.coroutines.*

@Composable
internal fun CachePanel(vm: MoonViewModel) {
    var bytes by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    LaunchedEffect(clearing) {
        try {
            if (clearing) {
                vm.clearCache()
                result = "缓存已清理"
            }
            bytes = vm.cacheBytes()
        } catch (e: Exception) {
            ensureActive()
            result = "无法访问缓存"
        } finally { clearing = false }
    }
    Text(bytes?.let { "资源与图片 · " + Formatter.formatFileSize(LocalContext.current, it) } ?: "正在计算缓存大小")
    Label("清理后保留账号、收藏、播放历史和断点。", Modifier.padding(vertical = 12.dp), 3)
    if (result.isNotBlank()) Text(result)
    Button({ clearing = true }, enabled = !clearing && bytes != null) { Text(if (clearing) "清理中" else "清理缓存") }
}
