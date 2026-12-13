package dev.asmrmoon.ui.detail

import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.FavoriteButton
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.CancellationException
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.model.Restriction
import dev.asmrmoon.data.remote.PasswordRequired
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** 独立详情页负责播放、进入目录和管理收藏。 */
@Composable
internal fun Details(
    item: MediaEntry, shell: Shell, close: () -> Unit, open: (MediaEntry) -> Unit,
    play: () -> Unit, favorite: () -> Unit, comments: () -> Unit,
    move: ((Int) -> Unit)?, above: Boolean, below: Boolean,
) {
    val folder = item.kind == MediaType.FOLDER
    val title = when {
        authorOf(item)?.path == item.path -> "作者资料"
        folder -> "目录详情"
        else -> "作品详情"
    }
    FullPage(close, title, actions = { FavoriteButton(shell, item) }) {
        DetailContent(item, shell, open, comments) { checked ->
            Button(onClick = { shell.access(checked) { if (folder) open(checked) else play() } },
                enabled = !checked.unavailable, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(if (folder) "查看作品" else "播放")
            }
            MenuRow(Icons.Rounded.BookmarkBorder, "管理站点收藏", onClick = favorite)
            if (move != null) Row {
                TextButton({ move(-1) }, enabled = above) { Text("上移收藏") }
                TextButton({ move(1) }, enabled = below) { Text("下移收藏") }
            }
        }
    }
}

/** 两个入口共用作品资料和评论。播放器标签只显示正文，播放控制由「正在播放」提供。 */
@Composable
internal fun DetailContent(
    item: MediaEntry, shell: Shell, open: (MediaEntry) -> Unit, comments: () -> Unit,
    squareCover: Boolean = false,
    actions: @Composable (MediaEntry) -> Unit = {},
) {
    var file by remember(item) { mutableStateOf<RemoteFile?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var attempt by remember(item) { mutableIntStateOf(0) }
    val vm = shell.vm
    val unlocked by vm.unlocked.collectAsStateWithLifecycle()
    val granted = item.path in unlocked
    var restriction by remember(item) { mutableStateOf(item.restriction) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(item, attempt, granted) {
        refreshing = attempt > 0
        error = null
        try {
            file = vm.catalog.details(item.path, attempt > 0 || granted)
            restriction = file?.locked?.restriction() ?: item.restriction?.takeUnless { it.reason == "password" && granted }
        } catch (_: PasswordRequired) {
            file = null
            restriction = Restriction("password")
        }
        catch (e: Exception) { if (e is CancellationException) throw e; error = describe(e) }
        finally { refreshing = false }
    }
    val author = authorOf(item)
    val folder = item.kind == MediaType.FOLDER
    RefreshArea(refreshing, { attempt++ }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 播放器内按原封面可用宽度的四分之三居中展示正方形，独立详情和目录保留横幅比例。
            val cover = if (squareCover) Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = 400.dp).fillMaxWidth(.75f).aspectRatio(1f) else Modifier.fillMaxWidth().height(208.dp)
            MoonArt(null, cover.clip(RoundedCornerShape(22.dp)))
            Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val labels = file?.label_list.names() ?: item.labels
            if (!labels.isNullOrEmpty()) Text(labels.joinToString("  ·  "), color = colors.primary)
            val checked = item.copy(restriction = restriction)
            restriction?.let { Label(it.message()) }
            if (author != null && author.path != item.path)
                TextButton({ open(author) }) { Text("作者主页 · ${author.name} ›") }
            actions(checked)
            val info = file
            if (info != null) {
                listOfNotNull(info.header, info.readme).filter { it.isNotBlank() }.distinct().forEach {
                    RichContent(it, if (folder) item.path.trimEnd('/') + "/" else item.path, shell)
                }
            } else if (error == null && restriction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { RetryHint(it) }
            MenuRow(Icons.Rounded.Forum, "评论区") { shell.access(checked, comments) }
            val context = LocalContext.current
            MenuRow(Icons.Rounded.Share, "分享链接") { shareResource(context, item.path) }
            HorizontalDivider()
            if (info != null) {
                if (!folder) Label(item.name.substringAfterLast('.').uppercase() + " · " + Formatter.formatFileSize(LocalContext.current, info.size))
                info.modified?.takeIf { it.isNotBlank() }?.let { Label("更新于 " + it.take(10)) }
            }
            Text(item.path, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
