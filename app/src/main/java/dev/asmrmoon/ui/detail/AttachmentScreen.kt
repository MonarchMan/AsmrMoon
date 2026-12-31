package dev.asmrmoon.ui.detail

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.AttachmentProblem
import dev.asmrmoon.domain.AttachmentKind
import dev.asmrmoon.domain.attachmentKind
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import kotlinx.coroutines.CancellationException

/** 只映射可公开的错误。取消请求时不显示失败文案。 */
private fun Exception.hint(): String = when (this) {
    is CancellationException -> throw this
    is AttachmentProblem -> message.orEmpty()
    is PasswordRequired -> "请先返回目录解锁"
    is SiteError -> if (status == 403) "暂无附件访问权限" else "站点暂时无法读取附件"
    else -> "无法读取附件，请检查文件或网络"
}

/** 附件独立于音视频列表，预览覆盖当前页面，关闭后保留分页和滚动位置。 */
@Composable
internal fun AttachmentScreen(shell: Shell, parent: String) {
    val owner by shell.vm.account.username.collectAsStateWithLifecycle()
    var preview by rememberSaveable(parent, owner) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Header("附件", shell::back)
        Box(Modifier.padding(horizontal = 16.dp)) {
            AttachmentBrowser(shell, parent, owner) { preview = it }
        }
    }
    preview?.let { AttachmentPreview(shell, it, false) { preview = null } }
}

/** 视频菜单只显示同名字幕；关闭字幕无需等待远端列表读取。 */
@Composable
internal fun SubtitleDialog(shell: Shell, video: String, close: () -> Unit) {
    val owner by shell.vm.account.username.collectAsStateWithLifecycle()
    val state = shell.vm.attachments
    Dialog(close) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(horizontal = 16.dp)) {
                Header("字幕", close)
                TextButton({ state.clear(); close() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("关闭字幕") }
                AttachmentBrowser(shell, video.substringBeforeLast('/').ifEmpty { "/" }, owner, video) { close() }
            }
        }
    }
}

/** 1、当前页与用户选择同时绑定账号和来源，切换身份会取消旧任务。2、只在点选后读取正文。 */
@Composable
private fun AttachmentBrowser(shell: Shell, parent: String, owner: String?, video: String? = null, open: (String) -> Unit) {
    val state = shell.vm.attachments
    val selected by state.subtitles.collectAsStateWithLifecycle()
    key(parent, owner, video) {
        var paths by remember { mutableStateOf(emptyList<String>()) }
        var page by remember { mutableIntStateOf(1) }
        var retry by remember { mutableIntStateOf(0) }
        var next by remember { mutableStateOf<Int?>(null) }
        var local by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(true) }
        var choosing by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(page, retry) {
            busy = true
            error = null
            try {
                val result = state.list(parent, video, page, owner)
                paths = if (page == 1 || result.local != local) result.paths else (paths + result.paths).distinct()
                next = result.next
                local = result.local
            } catch (e: Exception) { error = e.hint() }
            busy = false
        }
        LaunchedEffect(choosing) {
            val path = choosing ?: return@LaunchedEffect
            if (video != null) {
                try {
                    state.choose(video, path, local, owner)
                    open(path)
                } catch (e: Exception) { error = e.hint() }
                choosing = null
            }
        }
        val working = busy || choosing != null
        RefreshArea(working, { page = 1; retry++ }) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                error?.let { item { RetryHint(it) } }
                if (!working && error == null && paths.isEmpty() && next == null) item {
                    val label = when {
                        video == null -> "当前目录没有可预览的附件"
                        local -> "本地没有同名字幕"
                        else -> "当前目录没有同名字幕"
                    }
                    Label(label, Modifier.padding(vertical = 18.dp), lines = 2)
                }
                items(paths, key = { it }) { path ->
                    Row(Modifier.fillMaxWidth().rowPress(enabled = !working) {
                        error = null
                        if (video == null) open(path) else choosing = path
                    }.heightIn(min = ResourceListStyle.rowHeight), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                        ResourcePlaceholder(when (attachmentKind(path)) {
                            AttachmentKind.IMAGE -> Icons.Rounded.Image
                            AttachmentKind.SUBTITLE -> Icons.Rounded.Subtitles
                            else -> Icons.Rounded.Description
                        })
                        ResourceTitle(path.substringAfterLast('/'), Modifier.weight(1f))
                        if (video != null && selected?.path == path)
                            Icon(Icons.Rounded.Check, "已选字幕", Modifier.size(ResourceListStyle.action))
                    }
                }
                next?.let { index -> item {
                    TextButton({ page = index; retry++ }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = !working) { Text("继续查找") }
                } }
            }
        }
    }
}

/** 本地入口始终从下载索引读取。文本只做纯文本布局，不加载 Markdown、HTML 中的远程资源。 */
@Composable
internal fun AttachmentPreview(shell: Shell, path: String, local: Boolean, close: () -> Unit) {
    val owner by shell.vm.account.username.collectAsStateWithLifecycle()
    key(path, owner, local) {
        var reload by remember { mutableIntStateOf(0) }
        var data by remember { mutableStateOf<Preview?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(reload) {
            error = null
            try { data = shell.vm.attachments.preview(path, local, owner) }
            catch (e: Exception) { error = e.hint() }
        }
        Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding()) {
                    Header(path.substringAfterLast('/'), close)
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        when (val content = data) {
                            is Preview.Picture -> ZoomPicture(content, path.substringAfterLast('/'))
                            is Preview.Document -> SelectionContainer {
                                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
                                    if (content.sections.isEmpty()) item { Label("文件内容为空") }
                                    items(content.sections) { Text(it) }
                                }
                            }
                            null -> RefreshArea(error == null, { reload++ }) {
                                LazyColumn(Modifier.fillMaxSize()) { error?.let { item { RetryHint(it) } } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 旋转后按原图的适配比例换算位移，再按新视口限位，避免旧方向上的拖动把图片推到屏幕外。 */
internal fun picturePan(image: IntSize, viewport: IntSize, zoom: Float, shift: Offset, previous: IntSize = viewport): Offset {
    if (zoom <= 1f || image.width <= 0 || image.height <= 0) return Offset.Zero
    fun fit(size: IntSize) = minOf(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
    val scale = fit(viewport)
    val before = fit(previous)
    if (scale <= 0f || before <= 0f) return Offset.Zero
    val position = shift * (scale / before)
    val x = ((image.width * scale * zoom - viewport.width) / 2).coerceAtLeast(0f)
    val y = ((image.height * scale * zoom - viewport.height) / 2).coerceAtLeast(0f)
    return Offset(position.x.coerceIn(-x, x), position.y.coerceIn(-y, y))
}

/** 手势基于触点缩放，窗口变化时尽量保留原图在视口中心的那一点。 */
@Composable
private fun ZoomPicture(picture: Preview.Picture, name: String) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val image = IntSize(picture.bitmap.width, picture.bitmap.height)
    val transform = rememberTransformableState { center, scale, delta, _ ->
        val anchor = if (center.isSpecified) center - Offset(size.width / 2f, size.height / 2f) else Offset.Zero
        val before = zoom
        zoom = (before * scale).coerceIn(1f, 5f)
        val position = anchor + (shift - anchor) * (zoom / before) + delta
        shift = picturePan(image, size, zoom, position)
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged {
        shift = picturePan(image, it, zoom, shift, size)
        size = it
    }.transformable(transform)) {
        Image(remember(picture) { picture.bitmap.asImageBitmap() }, name, Modifier.matchParentSize().graphicsLayer {
            scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y
        })
    }
}
