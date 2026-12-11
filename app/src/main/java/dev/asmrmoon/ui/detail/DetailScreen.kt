package dev.asmrmoon.ui.detail

import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.navigation.MoonViewModel
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.CancellationException

@Composable
fun Details(item: MediaEntry, vm: MoonViewModel, close: () -> Unit, open: (MediaEntry) -> Unit,
            play: () -> Unit, favorite: (() -> Unit)?, comments: () -> Unit, move: ((Int) -> Unit)?, above: Boolean, below: Boolean) {
    var file by remember(item) { mutableStateOf<RemoteFile?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var attempt by remember(item) { mutableIntStateOf(0) }
    val favorites by vm.library.favorites.collectAsStateWithLifecycle()
    val liked = favorites.any { it.path == item.path }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(item, attempt) {
        refreshing = attempt > 0
        error = null
        try { file = vm.catalog.details(item.path, attempt > 0) }
        catch (e: Exception) { if (e is CancellationException) throw e; error = describe(e) }
        finally { refreshing = false }
    }
    val author = authorOf(item)
    val folder = item.kind == MediaType.FOLDER
    FullPage(close, when {
        author?.path == item.path -> "作者资料"
        folder -> "目录详情"
        else -> "作品详情"
    }, actions = {
        Glyph(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (liked) "取消本地收藏" else "加入本地收藏") { vm.library.favorite(item, !liked) }
    }) {
        RefreshArea(refreshing, { attempt++ }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MoonArt(item, Modifier.fillMaxWidth().height(208.dp).clip(RoundedCornerShape(22.dp)))
            Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (author != null && author.path != item.path)
                TextButton({ open(author) }) { Text("作者主页 · ${author.name} ›") }
            Button(onClick = { if (folder) open(item) else play() }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(if (folder) "查看作品" else "播放")
            }
            if (favorite != null) MenuRow(Icons.Rounded.BookmarkBorder, "管理站点收藏", onClick = favorite)
            if (move != null) Row {
                TextButton({ move(-1) }, enabled = above) { Text("上移收藏") }
                TextButton({ move(1) }, enabled = below) { Text("下移收藏") }
            }
            val info = file
            if (info != null) {
                listOfNotNull(info.header, info.readme).filter { it.isNotBlank() }.distinct().forEach { Text(it) }
            } else if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { RetryHint(it) }
            MenuRow(Icons.Rounded.Forum, "评论区", onClick = comments)
            HorizontalDivider()
            if (info != null) {
                if (!folder) Label(item.name.substringAfterLast('.').uppercase() + " · " + Formatter.formatFileSize(LocalContext.current, info.size))
                info.modified?.takeIf { it.isNotBlank() }?.let { Label("更新于 " + it.take(10)) }
            }
            Text(item.path, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    }
}
