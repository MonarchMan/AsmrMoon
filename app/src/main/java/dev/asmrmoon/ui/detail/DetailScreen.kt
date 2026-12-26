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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.DeviceReference
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Restriction
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.ui.components.FavoriteButton
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.modifiedDate
import kotlinx.coroutines.CancellationException

/** 独立详情与播放详情使用同一分栏条件，低矮横屏也给正文留出完整高度。 */
internal fun useSplitDetail(width: Dp, height: Dp): Boolean =
    width > height && (width >= 600.dp || (width >= 480.dp && height < 480.dp))

/** 独立详情页负责播放、进入目录和管理收藏。 */
@Composable
internal fun Details(
    item: MediaEntry, shell: Shell, close: () -> Unit, open: (MediaEntry) -> Unit,
    play: () -> Unit, favorite: () -> Unit, comments: () -> Unit,
    move: ((Int) -> Unit)?, above: Boolean, below: Boolean, localOnly: Boolean,
    favoriteTarget: FavoriteDestination?, knownSite: Boolean,
) {
    val folder = item.kind == MediaType.FOLDER
    val device = item.origin == MediaOrigin.DEVICE
    val title = when {
        device -> "作品详情"
        authorOf(item)?.path == item.path -> "作者资料"
        folder -> "目录详情"
        else -> "作品详情"
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = !folder && useSplitDetail(maxWidth, maxHeight)
        FullPage(close, title, actions = {
            FavoriteButton(shell, item, knownSite, favoriteTarget)
        }) {
            DetailContent(item, shell, open, comments, landscape = split, localOnly = localOnly) { checked ->
                Button(onClick = { shell.access(checked) { if (folder) open(checked) else play() } },
                    enabled = !checked.unavailable, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                    Text(if (folder) "查看作品" else "播放")
                }
                if (device) return@DetailContent
                MenuRow(Icons.Rounded.BookmarkBorder, "管理站点收藏", onClick = favorite)
                if (move != null) FlowRow {
                    TextButton({ move(-1) }, enabled = above) { Text("上移收藏") }
                    TextButton({ move(1) }, enabled = below) { Text("下移收藏") }
                }
            }
        }
    }
}

/** 两个入口共用作品资料。播放器标签只显示正文，播放控制由「正在播放」提供。 */
@Composable
internal fun DetailContent(
    item: MediaEntry, shell: Shell, open: (MediaEntry) -> Unit, comments: () -> Unit,
    inPlayer: Boolean = false, landscape: Boolean = false, localOnly: Boolean = inPlayer && shell.vm.player.localOnly(item.path),
    actions: @Composable (MediaEntry) -> Unit = {},
) {
    // 1、本机标识只查询本地索引。切歌或进入独立详情时都不会启动站点资料、作者或评论请求。
    if (item.origin == MediaOrigin.DEVICE) {
        val index by shell.vm.device.index.collectAsStateWithLifecycle()
        val current = index?.get(item.path) ?: item
        DetailLayout(current, inPlayer, landscape) {
            DeviceFacts(current, actions)
        }
        return
    }
    // 2、仅站点作品解析访问限制并提供主动刷新。
    var file by remember(item) { mutableStateOf<RemoteFile?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    var attempt by remember(item) { mutableIntStateOf(0) }
    val vm = shell.vm
    val unlocked by vm.unlocked.collectAsStateWithLifecycle()
    val granted = item.path in unlocked
    var restriction by remember(item) { mutableStateOf(item.restriction) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(item, attempt, granted, localOnly) {
        // 已下载的站点作品首次展开只读现有资料。主动下拉刷新时再访问站点。
        if (localOnly && attempt == 0) return@LaunchedEffect
        refreshing = true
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
    DetailLayout(item, inPlayer, landscape, refreshing, { attempt++ }) {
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
        }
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

/** 本机资料缺失时省略字段，艺术家仅作文本展示，文件名保留完整扩展名。 */
@Composable
private fun DeviceFacts(item: MediaEntry, actions: @Composable (MediaEntry) -> Unit) {
    val info = item.device ?: return
    if (info.reference != DeviceReference.INDEXED) {
        Label("可从收藏、歌单或播放历史中移除此记录。", lines = 3)
        return
    }
    info.artist?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
    }
    if (item.unavailable) Label("文件暂不可用")
    actions(item)
    HorizontalDivider()
    val type = if (item.kind == MediaType.VIDEO) "视频" else "音频"
    val format = info.fileName.substringAfterLast('.', "").takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
    DeviceField("类型", if (format == null) type else "$type · ${format.uppercase()}")
    info.durationMs?.takeIf { it > 0 }?.let { DeviceField("时长", clock(it)) }
    val width = info.width
    val height = info.height
    if (item.kind == MediaType.VIDEO && width != null && width > 0 && height != null && height > 0) {
        DeviceField("分辨率", "$width × $height")
    }
    item.bytes?.takeIf { it > 0 }?.let { DeviceField("大小", Formatter.formatFileSize(LocalContext.current, it)) }
    modifiedDate(item.modified)?.let { DeviceField("修改日期", it) }
    DeviceField("文件名", info.fileName)
}

/** 两列按剩余宽度折行，长文件名和大字号仍可在正文中完整阅读。 */
@Composable
private fun DeviceField(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 两类作品共用封面尺寸。山水图先行，本机媒体仅叠加本地封面。 */
@Composable
private fun DetailCover(item: MediaEntry, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(22.dp))) {
        MoonArt(null, Modifier.matchParentSize())
        if (item.origin == MediaOrigin.DEVICE) Cover(item, Modifier.matchParentSize(), cachedOnly = true)
    }
}

/** 竖屏使用顶部封面，横屏在左侧固定方图。站点资料的刷新手势仅作用于正文。 */
@Composable
private fun DetailLayout(
    item: MediaEntry, inPlayer: Boolean, landscape: Boolean,
    refreshing: Boolean = false, refresh: (() -> Unit)? = null, content: @Composable () -> Unit,
) {
    // 1、切换布局只重新定位正文，已取得的资料、权限和请求仍由当前作品持有。
    val scroll = key(item.path, landscape) { rememberScrollState() }
    val column: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)
            .padding(top = if (landscape) 12.dp else 0.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 12.dp)) {
            if (!landscape) {
                val cover = if (inPlayer) Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 400.dp).fillMaxWidth(.75f).aspectRatio(1f)
                else Modifier.fillMaxWidth().height(if (isShortLandscape()) 104.dp else 208.dp)
                DetailCover(item, cover)
            }
            // 2、正在播放只显示一行，切到详情后可通读完整标题。索引尚未就绪时不展示内部标识。
            val title = if (item.origin == MediaOrigin.DEVICE && item.device == null) "本地媒体" else item.title
            Text(title, style = if (landscape) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
    val body: @Composable () -> Unit = {
        if (refresh != null) RefreshArea(refreshing, refresh, column) else column()
    }
    if (!landscape) {
        body()
        return
    }

    // 3、封面只受可用栏宽和高度约束。让正文单独接收下拉刷新，封面区可直接下滑收起播放器。
    Row(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center) {
            val side = minOf(300.dp, maxWidth * .75f, maxHeight)
            DetailCover(item, Modifier.size(side))
        }
        Box(Modifier.weight(1f).fillMaxHeight()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
            .padding(horizontal = 6.dp)) { body() }
    }
}
