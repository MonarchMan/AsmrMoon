package dev.asmrmoon.ui.components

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.theme.selectedSurface
import dev.asmrmoon.util.modifiedDate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*

/** 列表、网格与听听共用分组入口。只有实际收录了子项的目录才在收藏内打开。 */
internal class ResourceGroups(private val tree: ResourceHierarchy, val enter: (MediaEntry) -> Unit) {
    fun contains(entry: MediaEntry) = tree.childrenOf(entry.path).isNotEmpty()
    fun label(entry: MediaEntry): String? = tree.childrenOf(entry.path).size.takeIf { it > 0 }?.let { "$it 项收藏" }
}

/** 收藏点击校验归属当前页面。离开列表即取消，不会在其他页面突然播放。 */
@Composable
internal fun resourceOpen(entry: MediaEntry, shell: Shell, rows: List<MediaEntry>, cloud: Boolean,
    groups: ResourceGroups? = null): () -> Unit {
    if (entry.device != null && entry.kind == MediaType.FOLDER) return {
        shell.folder(entry)
    }
    // 查看已有收藏不依赖父目录的可用性。访问原目录仍走下方站点校验。
    if (groups != null && groups.contains(entry)) return { groups.enter(entry) }
    val page = LocalQueuePage.current
    val history = LocalLibrarySection.current == LibrarySection.HISTORY
    val scope = rememberCoroutineScope()
    var pending by remember(entry.path) { mutableStateOf(false) }
    return {
        if (!pending) scope.launch {
            pending = true
            try {
                val item = shell.vm.offline.value[entry.path]?.entry ?:
                    if (cloud && entry.restriction == null) shell.vm.library.site.resolve(entry) else entry
                when {
                    item.unavailable && item.device != null -> shell.unavailable(item)
                    item.unavailable -> shell.ui.message("收藏资源已失效，可通过更多菜单移除")
                    item.kind == MediaType.FOLDER -> shell.folder(item)
                    else -> shell.start(item, rows.map { if (it.path == item.path) item else it },
                        single = history, page = page)
                }
            } catch (e: Exception) { ensureActive(); shell.ui.message(describe(e)) }
            finally { pending = false }
        }
    }
}

/** 下载标识靠近路径，不另起一行。先分配图标宽度，过长文字仍由原控件处理。 */
@Composable
internal fun DownloadLabel(downloaded: Boolean, content: @Composable () -> Unit) {
    if (!downloaded) content()
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Rounded.DownloadDone, "已下载", Modifier.size(16.dp), tint = colors.primary)
        Box(Modifier.weight(1f, fill = false)) { content() }
    }
}

/** 列表和网格共用访问提示，标签过长时沿用长按查看全文的交互。 */
@Composable
internal fun ResourceMeta(entry: MediaEntry, shell: Shell, previewOnHold: Boolean = true) {
    if (entry.unavailable) Text("资源已失效", style = MaterialTheme.typography.labelMedium, color = colors.error)
    entry.restriction?.let { lock ->
        val unlocked by shell.vm.unlocked.collectAsStateWithLifecycle()
        if (lock.reason != "password" || entry.path !in unlocked) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(15.dp), tint = colors.primary)
                NameText(lock.message(), Modifier.padding(start = 3.dp), color = colors.primary, previewOnHold = previewOnHold,
                    fontSize = MaterialTheme.typography.labelSmall.fontSize)
            }
        }
    }
    if (!entry.labels.isNullOrEmpty()) NameText(entry.labels.joinToString(" · "),
        fontSize = MaterialTheme.typography.labelSmall.fontSize, color = colors.onSurfaceVariant, previewOnHold = previewOnHold)
    entry.bytes?.let { Label(android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, it)) }
}

/** 首页预览按实际展示行数绘制首尾圆角，完整列表按来源总数绘制。 */
@Composable
internal fun TrackRow(entry: MediaEntry, shell: Shell, source: List<MediaEntry>, modifier: Modifier = Modifier, subtitle: String? = null,
    cloud: Boolean = false, showAuthor: Boolean = true, groupIndex: Int? = null, previewCount: Int? = null,
    selection: ResourceSelection? = null, select: (() -> Unit)? = null, groups: ResourceGroups? = null,
    subtitleContent: (@Composable (MediaEntry) -> Unit)? = null) {
    val folder = entry.kind == MediaType.FOLDER
    val active = selection?.checked?.contains(entry.path) ?: (shell.playback.path == entry.path)
    val author = authorOf(entry)
    val open = resourceOpen(entry, shell, source, cloud, groups)
    val grouped = groupIndex != null
    val preview = previewCount != null
    val coverSize = if (grouped) 46.dp else 52.dp
    val container = if (groupIndex == null) Modifier.clip(RoundedCornerShape(14.dp))
        else Modifier.resourceGroup(groupIndex, previewCount ?: source.size)
    Row(modifier.fillMaxWidth().then(container)
        .then(if (active) Modifier.background(selectedSurface(if (grouped) colors.surface else colors.background)) else Modifier)
        .resourceTarget(entry.path, selection, select, open)
        .then(if (grouped) Modifier.padding(start = 12.dp, end = 3.dp) else Modifier)
        .heightIn(min = if (grouped) 66.dp else 72.dp), verticalAlignment = Alignment.CenterVertically) {
        if (folder && author == null) {
            Box(Modifier.size(coverSize).clip(RoundedCornerShape(13.dp)).background(colors.surfaceVariant), Alignment.Center) {
                Icon(if (grouped) Icons.Rounded.FolderOpen else Icons.Rounded.Folder, null,
                    Modifier.size(if (grouped) 28.dp else 32.dp), tint = colors.primary)
            }
        } else MoonArt(entry, Modifier.size(coverSize), author?.path == entry.path)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
            val previewOnHold = selection != null || select == null
            val offline by shell.vm.offline.collectAsStateWithLifecycle()
            val downloaded = !preview && entry.path in offline
            val description = groups?.label(entry) ?: subtitle ?: if (folder || !showAuthor) null else author?.name ?: entry.name.substringAfterLast('.').uppercase()
            DownloadLabel(downloaded && (subtitleContent != null || description.isNullOrBlank())) {
                NameText(entry.title, fontWeight = FontWeight.Medium, previewOnHold = previewOnHold,
                    color = if (active) colors.primary else colors.onSurface)
            }
            if (subtitleContent != null) subtitleContent(entry)
            else if (!description.isNullOrBlank()) DownloadLabel(downloaded) {
                if (!folder && selection == null && showAuthor && author != null && author.path != entry.path) {
                    val press = rememberPress(entry.path)
                    NameText(description, Modifier.resourceTarget(entry.path, null, select, { shell.locate(entry, author) }, press)
                        .textPress(press),
                        previewOnHold = previewOnHold,
                        color = colors.onSurfaceVariant, fontSize = MaterialTheme.typography.bodySmall.fontSize)
                } else Label(description)
            }
            if (!preview || entry.restriction != null || entry.unavailable) ResourceMeta(entry, shell, previewOnHold)
        }
        val date = remember(entry.modified) { modifiedDate(entry.modified) }
        // 世界根目录只保留日期和更多。作者目录、子目录与普通媒体共用两行尾部布局。
        val inlineDate = folder && grouped
        if (inlineDate && !preview && date != null) UpdatedDate(date)
        if (selection != null) selection.Mark(entry.path, Modifier.padding(12.dp))
        else Column(horizontalAlignment = Alignment.End) {
            if (!inlineDate && !preview && date != null) UpdatedDate(date, Modifier.padding(end = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) Icon(Icons.Rounded.GraphicEq, "当前作品", tint = colors.primary)
                if (!inlineDate && !preview) FavoriteButton(shell, entry, cloud)
                ResourceMenu(shell, entry, source, cloud)
            }
        }
    }
}

@Composable
private fun UpdatedDate(date: String, modifier: Modifier = Modifier) {
    Text(date, modifier, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, color = colors.onSurfaceVariant)
}
