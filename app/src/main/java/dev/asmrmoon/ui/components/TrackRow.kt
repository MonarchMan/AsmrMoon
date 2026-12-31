package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Restriction
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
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

/** 下载勾固定在名称下方，列表紧贴第二行信息，网格沿用居中排版。没有副标题时单独显示。 */
@Composable
internal fun ColumnScope.DownloadLabel(downloaded: Boolean, grid: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    if (!downloaded) content()
    else Row {
        val style = if (grid) MaterialTheme.typography.bodySmall else ResourceListStyle.caption
        val firstLine = with(LocalDensity.current) { style.lineHeight.toDp() }
        Box(Modifier.heightIn(min = firstLine), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.DownloadDone, "已下载", Modifier.size(16.dp), tint = colors.primary)
        }
        Column(Modifier.weight(1f, fill = false).padding(start = 4.dp),
            horizontalAlignment = if (grid) Alignment.CenterHorizontally else Alignment.Start, content = content)
    }
}

/** 已经解锁的密码目录恢复显示普通副标题，会员限制仍以站点为准。 */
@Composable
private fun visibleRestriction(entry: MediaEntry, shell: Shell): Restriction? {
    val lock = entry.restriction ?: return null
    if (lock.reason != "password") return lock
    val unlocked by shell.vm.unlocked.collectAsStateWithLifecycle()
    return lock.takeUnless { entry.path in unlocked }
}

/** 访问限制使用锁标识和明确原因。列表仅占第二行，网格保留原先的提示字号。 */
@Composable
private fun AccessHint(lock: Restriction, previewOnHold: Boolean, list: Boolean) {
    val hint = if (list) ResourceListStyle.caption else MaterialTheme.typography.labelSmall
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(15.dp), tint = colors.primary)
        NameText(lock.message(), Modifier.padding(start = 3.dp), color = colors.primary, previewOnHold = previewOnHold,
            fontSize = hint.fontSize, lineHeight = if (list) hint.lineHeight else TextUnit.Unspecified)
    }
}

/** 网格保留原有的分行标签、访问提示与文件大小，不参与列表副标题合并。 */
@Composable
internal fun ResourceMeta(entry: MediaEntry, shell: Shell, previewOnHold: Boolean = true) {
    if (entry.unavailable) Text("资源已失效", style = MaterialTheme.typography.labelMedium, color = colors.error)
    visibleRestriction(entry, shell)?.let { AccessHint(it, previewOnHold, list = false) }
    if (!entry.labels.isNullOrEmpty()) NameText(entry.labels.joinToString(" · "),
        fontSize = MaterialTheme.typography.labelSmall.fontSize,
        color = colors.onSurfaceVariant, previewOnHold = previewOnHold)
    resourceSize(entry.bytes)?.let { Label(it) }
}

/** 首页预览按实际展示行数绘制首尾圆角，完整列表按来源总数绘制。 */
@Composable
internal fun TrackRow(entry: MediaEntry, shell: Shell, source: List<MediaEntry>, modifier: Modifier = Modifier, subtitle: String? = null,
    cloud: Boolean = false, showAuthor: Boolean = true, groupIndex: Int? = null, previewCount: Int? = null,
    selection: ResourceSelection? = null, select: (() -> Unit)? = null, groups: ResourceGroups? = null,
    subtitleContent: (@Composable (MediaEntry) -> Unit)? = null, world: Boolean = false) {
    val folder = entry.kind == MediaType.FOLDER
    val active = selection?.checked?.contains(entry.path) ?: (shell.playback.path == entry.path)
    val author = authorOf(entry)
    val open = resourceOpen(entry, shell, source, cloud, groups)
    val grouped = groupIndex != null
    val preview = previewCount != null
    val coverSize = if (preview) ResourceListStyle.compactCover else ResourceListStyle.cover
    val container = if (groupIndex == null) Modifier.clip(RoundedCornerShape(14.dp))
        else Modifier.resourceGroup(groupIndex, previewCount ?: source.size, coverSize)
    Row(modifier.fillMaxWidth().then(container)
        .then(if (active) Modifier.background(selectedSurface(if (grouped) colors.surface else colors.background)) else Modifier)
        .resourceTarget(entry.path, selection, select, open)
        .then(if (grouped) Modifier.padding(start = ResourceListStyle.groupInset, end = if (world) 0.dp else 3.dp) else Modifier)
        .heightIn(min = ResourceListStyle.rowHeightFor(coverSize)), verticalAlignment = Alignment.CenterVertically) {
        if (folder && author == null) {
            ResourcePlaceholder(if (grouped) Icons.Rounded.FolderOpen else Icons.Rounded.Folder, size = coverSize)
        } else ResourceArt(entry, round = author?.path == entry.path, size = coverSize)
        Column(Modifier.weight(1f).padding(horizontal = ResourceListStyle.gap, vertical = ResourceListStyle.textPadding)) {
            val previewOnHold = selection != null || select == null
            val offline by shell.vm.offline.collectAsStateWithLifecycle()
            val downloaded = !preview && entry.path in offline
            ResourceTitle(entry.title, previewOnHold = previewOnHold,
                color = if (active) colors.primary else colors.onSurface)
            DownloadLabel(downloaded) {
                // 1、访问状态优先。历史和本机媒体自行组合进度或时长，避免重复追加文件大小。
                val lock = visibleRestriction(entry, shell)
                when {
                    entry.unavailable -> ResourceLabel("资源已失效", color = colors.error)
                    lock != null -> AccessHint(lock, previewOnHold, list = true)
                    subtitleContent != null -> subtitleContent(entry)
                    else -> {
                        val description = groups?.label(entry) ?: subtitle ?: if (folder || !showAuthor) null
                            else author?.name ?: entry.name.substringAfterLast('.').uppercase()
                        // 2、署名和搜索路径可单独打开作者目录。标签、大小及分隔点不继承该点击动作。
                        val link = if (!folder && selection == null && showAuthor && author != null && author.path != entry.path) {
                            val press = rememberPress(entry.path)
                            Modifier.resourceTarget(entry.path, null, select, { shell.locate(entry, author) }, press).textPress(press)
                        } else Modifier
                        ResourceByline(description?.takeIf { it.isNotBlank() }, link,
                            size = if (preview) null else resourceSize(entry.bytes),
                            tags = if (preview) null else entry.labels?.joinToString(" · ")?.takeIf { it.isNotBlank() },
                            previewOnHold = previewOnHold)
                    }
                }
            }
        }
        val date = remember(entry.modified) { modifiedDate(entry.modified) }
        // 世界根目录只保留日期和更多。作者目录、子目录与普通媒体共用两行尾部布局。
        val inlineDate = folder && grouped
        if (inlineDate && !preview && date != null) UpdatedDate(date)
        if (selection != null) selection.Mark(entry.path, Modifier.padding(12.dp))
        else {
            // 播放标记不参与日期居中。单个按钮保持原位，两个图标只在各自热区内靠拢。
            if (active) Icon(Icons.Rounded.GraphicEq, "当前作品", Modifier.size(ResourceListStyle.action), tint = colors.primary)
            val paired = !inlineDate && !preview && shell.hasFavoriteButton(entry)
            TrackActions(shell, entry, source, cloud, paired, date.takeUnless { inlineDate || preview }, world)
        }
    }
}

/** 日期占用图标上方的留白，文字自身保留独立的读屏区域。点击日期不会误收藏或展开菜单。 */
@Composable
private fun TrackActions(shell: Shell, entry: MediaEntry, source: List<MediaEntry>, cloud: Boolean,
    paired: Boolean, date: String?, world: Boolean) {
    val style = ResourceListStyle
    // 1、日期变宽后会占满按钮上沿，导致系统裁短读屏热区。大字号和单按钮都为日期单独留高。
    val compact = paired && LocalDensity.current.fontScale <= style.compactDateMaxScale
    val favorite = if (world) style.directoryFavorite else style.favorite
    val more = when {
        world && !paired -> style.button.copy(x = style.rootMenuOffset)
        world -> style.button
        paired -> style.more
        else -> style.button
    }
    val spacing = if (compact) -style.dateInset else 0.dp
    val alignEnd = world && paired
    val dateArea = if (alignEnd) Modifier.widthIn(min = style.directoryDateWidth).wrapContentWidth() else Modifier
    Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing)) {
        if (date != null) UpdatedDate(date, dateArea.zIndex(1f).padding(top = style.textPadding)
            .pointerInput(Unit) { detectTapGestures(onTap = {}) })
        // 2、按钮分别接收点击，日期之外的空白仍能直接操作，竖向滚动交还给列表。
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (paired) FavoriteButton(shell, entry, cloud,
                iconStyle = if (date == null) favorite else style.dated(favorite, compact))
            ResourceMenu(shell, entry, source, cloud, buttonIcon = if (date == null) more else style.dated(more, compact))
        }
    }
}

/** 根目录行内日期和作品操作区的日期共用字号。 */
@Composable
private fun UpdatedDate(date: String, modifier: Modifier = Modifier) {
    Text(date, modifier, style = ResourceListStyle.date, maxLines = 1, color = colors.onSurfaceVariant)
}
