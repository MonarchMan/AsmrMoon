package dev.asmrmoon.ui.detail

import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.DeviceReference
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.ui.components.FavoriteButton
import dev.asmrmoon.ui.components.favoriteChecked
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.MoonIconButton
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.modifiedDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** 独立详情与播放详情使用同一分栏条件，低矮横屏也给正文留出完整高度。 */
internal fun useSplitDetail(width: Dp, height: Dp): Boolean =
    width > height && (width >= 600.dp || (width >= 480.dp && height < 480.dp))

/** 独立详情页负责播放、进入目录和管理收藏。 */
@Composable
internal fun Details(
    item: MediaEntry, shell: Shell, close: () -> Unit, open: (MediaEntry) -> Unit,
    play: () -> Unit, comments: () -> Unit,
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
                // 此行只操作站点，与顶栏爱心跟随的来源相互独立。
                val saved = favoriteChecked(shell, item, knownSite, FavoriteDestination.SITE)
                MenuRow(if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    if (saved) "取消站点收藏" else "加入站点收藏") {
                    shell.favorite(item, saved, FavoriteDestination.SITE)
                }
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
            DeviceFacts(current, actions) { shell.locate(current) }
        }
        return
    }
    // 2、资料与当前账号、作品和离线策略绑定。换曲或退出时取消请求，不干预播放。
    val vm = shell.vm
    val username by vm.account.username.collectAsStateWithLifecycle()
    val unlocked by vm.unlocked.collectAsStateWithLifecycle()
    val granted = item.path in unlocked
    val lock = item.restriction?.takeUnless { it.reason == "password" && granted }
    var load by remember(item.path, username, localOnly, granted) { mutableStateOf(DetailLoad(restriction = lock)) }
    var attempt by remember(item.path, username, localOnly) { mutableIntStateOf(0) }
    fun refresh() {
        if (load.loading) return
        load = load.begin()
        attempt++
    }
    LaunchedEffect(item.path, username, attempt, granted, localOnly) {
        // 2.a、从下载入口打开的作品只有在用户明确请求后才访问站点。
        if (localOnly && attempt == 0) return@LaunchedEffect
        load = load.begin()
        load = try {
            val file = vm.catalog.details(item.path, attempt > 0 || granted)
            ensureActive()
            DetailLoad(file, file.locked?.restriction() ?: lock)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            load.failed(e)
        }
    }
    val author = authorOf(item)
    val folder = item.kind == MediaType.FOLDER
    DetailLayout(item, inPlayer, landscape, load, ::refresh) {
        val info = load.file
        val labels = info?.label_list.names() ?: item.labels
        if (!labels.isNullOrEmpty()) Text(labels.joinToString("  ·  "), color = colors.primary)
        val checked = item.copy(restriction = load.restriction)
        // 3、密码与等级沿用站点权限流程。解锁后由 granted 变化触发重读，不重复发送请求。
        val restriction = load.restriction
        when {
            inPlayer && localOnly && attempt == 0 -> TextButton(::refresh) { Text("加载站点资料") }
            inPlayer && restriction != null -> TextButton({ shell.access(checked) {} }, enabled = !load.loading) {
                Text(restriction.message() + " ›")
            }
            inPlayer && load.denied -> {
                load.error?.let { Label(it, lines = 2) }
                TextButton({ shell.account() }) { Text(if (username == null) "登录" else "查看账号") }
            }
            restriction != null -> Label(restriction.message())
        }
        if (author != null && author.path != item.path)
            TextButton({ open(author) }) { Text("作者主页 · ${author.name} ›") }
        actions(checked)
        if (info != null) {
            listOfNotNull(info.header, info.readme).filter { it.isNotBlank() }.distinct().forEach {
                RichContent(it, if (folder) item.path.trimEnd('/') + "/" else item.path, shell)
            }
        }
        if (!inPlayer && !load.loading) load.error?.let { RetryHint(it) }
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

/** 本机资料缺失时省略字段，艺术家不映射到站点作者，文件名保留完整扩展名。 */
@Composable
private fun DeviceFacts(item: MediaEntry, actions: @Composable (MediaEntry) -> Unit, locate: () -> Unit) {
    val info = item.device ?: return
    if (info.reference != DeviceReference.INDEXED) {
        Label("可从收藏、歌单或播放历史中移除此记录。", lines = 3)
        return
    }
    info.artist?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
    }
    if (item.unavailable) Label("文件暂不可用")
    else TextButton(locate) { Text("所在目录 ›") }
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

/** 两类作品共用封面尺寸。本机媒体只叠加本地封面，播放器的站点资料由封面单独反馈。 */
@Composable
private fun DetailCover(item: MediaEntry, modifier: Modifier, load: DetailLoad, retry: (() -> Unit)?) {
    Box(modifier.clip(RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
        val masked = retry != null && load.retryCover
        val mask by animateFloatAsState(if (masked) 1f else 0f, tween(180), label = "资料重试遮罩")
        val art = Modifier.matchParentSize()
        MoonArt(null, if (mask > 0f) art.blur(8.dp * mask) else art)
        if (item.origin == MediaOrigin.DEVICE) Cover(item, Modifier.matchParentSize(), cachedOnly = true)
        if (retry == null) return@Box

        // 1、命中缓存不闪动。重试时按钮立即切换为进度环，直到成功才解除遮罩。
        var delayed by remember(load.loading) { mutableStateOf(false) }
        LaunchedEffect(load.loading) {
            if (load.loading) { delay(300); delayed = true }
        }
        // 2、Android 12 以下不支持实时模糊，仍用半透明暗色遮罩保证按钮对比度。
        if (mask > 0f) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .34f * mask)))
        if (masked || delayed) {
            Surface(shape = CircleShape, color = Color.Black.copy(alpha = .46f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = .24f))) {
                if (load.loading) {
                    CircularProgressIndicator(Modifier.size(52.dp).padding(14.dp)
                        .semantics { contentDescription = "正在加载作品资料" },
                        color = Color.White, strokeWidth = 2.dp)
                } else MoonIconButton(retry, Modifier.size(52.dp).semantics {
                    stateDescription = load.error.orEmpty()
                }) {
                    Icon(Icons.Rounded.Refresh, "重试作品资料", Modifier.size(26.dp), tint = Color.White)
                }
            }
        }
    }
}

/** 竖屏使用顶部封面，横屏在左侧固定方图。只有独立详情保留下拉刷新。 */
@Composable
private fun DetailLayout(
    item: MediaEntry, inPlayer: Boolean, landscape: Boolean,
    load: DetailLoad = DetailLoad(), refresh: (() -> Unit)? = null, content: @Composable () -> Unit,
) {
    // 1、切换布局只重新定位正文，已取得的资料、权限和请求仍由当前作品持有。
    val scroll = key(item.path, landscape) { rememberScrollState() }
    val retry = refresh.takeIf { inPlayer }
    val column: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().verticalScroll(scroll, enabled = !inPlayer || scroll.maxValue > 0)
            .padding(top = if (landscape) 12.dp else 0.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 12.dp)) {
            if (!landscape) {
                val cover = if (inPlayer) Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 400.dp).fillMaxWidth(.75f).aspectRatio(1f)
                else Modifier.fillMaxWidth().height(if (isShortLandscape()) 104.dp else 208.dp)
                DetailCover(item, cover, load, retry)
            }
            // 2、正在播放只显示一行，切到详情后可通读完整标题。索引尚未就绪时不展示内部标识。
            val title = if (item.origin == MediaOrigin.DEVICE && item.device == null) "本地媒体" else item.title
            Text(title, style = if (landscape) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
    val body: @Composable () -> Unit = {
        // 3、正文回到顶端后，剩余下拉距离在同一手势内交给 FullPlayer 收起。
        if (!inPlayer && refresh != null) RefreshArea(load.loading, refresh, column) else column()
    }
    if (!landscape) {
        body()
        return
    }

    // 4、封面只受可用栏宽和高度约束，横屏左右两栏都可下滑收起播放器。
    Row(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center) {
            val side = minOf(300.dp, maxWidth * .75f, maxHeight)
            DetailCover(item, Modifier.size(side), load, retry)
        }
        Box(Modifier.weight(1f).fillMaxHeight()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
            .padding(horizontal = 6.dp)) { body() }
    }
}
