package dev.asmrmoon.ui.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

/** 系统选择器只返回用户选中的音视频，授权与索引由仓库管理。 */
@Composable
internal fun DeviceMediaScreen(shell: Shell) {
    val state = shell.vm.device
    val index by state.index.collectAsStateWithLifecycle()
    val busy by state.busy.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), state::importFiles)
    fun choose() {
        try { picker.launch(arrayOf("audio/*", "video/*")) }
        catch (_: ActivityNotFoundException) { shell.ui.message("未找到系统文件选择器") }
    }
    val rows = remember(index) { index?.values.orEmpty().toList() }
    PageList(shell, "本地媒体", back = true, actions = {
        Glyph(Icons.Rounded.Add, "导入文件", !busy, ::choose)
    }) {
        if (index == null || busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (index != null && rows.isEmpty() && !busy) item {
            Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(46.dp), tint = colors.primary)
                Text("还没有本地媒体", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                Label("只记录文件位置，保留原文件", Modifier.padding(vertical = 8.dp))
                FilledTonalButton(::choose, Modifier.heightIn(min = 48.dp)) { Text("选择音视频") }
            }
        }
        itemsIndexed(rows, key = { _, entry -> entry.path }) { i, entry ->
            Row(Modifier.fillMaxWidth().resourceGroup(i, rows.size).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(if (entry.kind == MediaType.AUDIO) Icons.Rounded.MusicNote else Icons.Rounded.Movie,
                    null, Modifier.size(32.dp), tint = colors.primary)
                NameText(entry.name, Modifier.weight(1f))
            }
        }
    }
}
