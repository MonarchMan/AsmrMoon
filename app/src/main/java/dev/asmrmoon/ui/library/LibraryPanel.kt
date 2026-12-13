package dev.asmrmoon.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.remote.dto.FavoriteAuthor
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.CancellationException

/** 从根目录直达标签作品时，返回直接回到原目录；从标签全集进入时保留上一级。 */
internal data class LibraryTarget(val mode: String, val label: SiteLabel? = null)

@Composable
internal fun LibraryPanel(target: LibraryTarget, shell: Shell, close: () -> Unit) {
    val mode = target.mode
    val vm = shell.vm
    var label by remember(target) { mutableStateOf(target.label) }
    var labels by remember { mutableStateOf<List<SiteLabel>>(emptyList()) }
    var authors by remember { mutableStateOf<List<FavoriteAuthor>>(emptyList()) }
    var tagged by remember { mutableStateOf<List<MediaEntry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var retry by remember { mutableIntStateOf(0) }
    val rows = tagged
    LaunchedEffect(mode, label, retry) {
        error = null
        loading = true
        try {
            when (mode) {
                "收藏作者" -> authors = vm.catalog.authors()
                "标签" -> if (label == null) labels = vm.catalog.labels(retry > 0) else tagged = vm.catalog.tagged(label!!.id, retry > 0)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = describe(e)
        } finally { loading = false }
    }
    val nested = label != null && target.label == null
    androidx.activity.compose.BackHandler(nested && shell.ui.detail == null && shell.ui.actions == null) { label = null }
    FullPage({ if (nested) label = null else close() }, label?.name ?: mode) {
        RefreshArea(loading, { retry++ }) {
        LazyColumn(Modifier.fillMaxSize()) {
            error?.let { item { RetryHint(it) } }
            when {
                loading -> Unit

                mode == "收藏作者" -> {
                    item { TextButton({ vm.library.site.filter(null); close() }) { Text("全部收藏") } }
                    items(authors) { a -> TextButton({ vm.library.site.filter(a.author); close() }) {
                        Text("${a.author.orEmpty().ifBlank { "未知作者" }} · ${a.count}")
                    } }
                }
                mode == "标签" && label == null -> {
                    if (labels.isEmpty() && error == null) item { Text("站点暂无可用标签") }
                    items(labels) { l -> TextButton({ label = l }) { Text(l.name.orEmpty()) } }
                }
                rows.isEmpty() && error == null -> item { Text("此标签下暂无作品") }
                else -> items(rows) { row ->
                    Column(Modifier.fillMaxWidth().clickable {
                        if (row.kind == MediaType.FOLDER) shell.folder(row) else shell.start(row, rows)
                        close()
                    }.padding(vertical = 12.dp)) {
                        Text(row.name)
                        val sec = vm.library.resumeAt(row.path) / 1000
                        Text(if (sec > 0) "续播 · ${sec / 60}分${sec % 60}秒" else row.path.substringBeforeLast('/'),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
        }
    }
    }
}
