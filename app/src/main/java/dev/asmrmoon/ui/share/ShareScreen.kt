package dev.asmrmoon.ui.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import dev.asmrmoon.domain.ShareLink
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.playback.PREVIEW_ID
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

/** 分享页面沿用全屏转场。外部 Intent 只会打开询问页，绝不直接加载媒体。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShareScreen(shell: Shell, link: ShareLink, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(link) { shell.vm.shareSession(link, scope) }
    DisposableEffect(state) { onDispose { state.close() } }
    val directory = state.directory
    val file = state.selected
    val info = state.info
    BackHandler(state.canGoBack && shell.ui.share == link) { state.back() }
    FullPage({ if (state.canGoBack) state.back() else close() },
        file?.name ?: directory?.entry?.name ?: "站点分享",
        hideHeader = state.passwordRequired && isShortLandscape() && WindowInsets.isImeVisible) {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!state.passwordRequired) state.error?.let { Text(it, Modifier.padding(vertical = 10.dp), color = colors.error) }
        when {
            state.playing -> Preview(shell)
            directory != null && file == null -> ShareRows(state, directory)
            else -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Group {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MenuIcon(if (state.passwordRequired) Icons.Rounded.Lock else Icons.Rounded.Link)
                        Text(info?.name?.takeIf { it.isNotBlank() } ?: "来自 asmrmoon.com 的分享",
                            style = MaterialTheme.typography.titleMedium)
                        when {
                            state.passwordRequired -> {
                                state.error?.let { Text(it, color = colors.error) }
                                SharePassword(state)
                            }
                            file != null -> {
                                val warning = when {
                                    info?.burn_after_read == true -> "该分享仅可访问一次。"
                                    (info?.access_limit ?: 0) > 0L && info?.remaining_accesses != null ->
                                        "打开时剩余 " + info.remaining_accesses + " 次访问机会。"
                                    else -> ""
                                }
                                if (file.kind == null) Text("暂不支持预览此类文件") else {
                                    Text(warning + "播放、拖动进度或重试可能消耗访问次数。退出预览后恢复原队列。")
                                    Button(state::play, enabled = !state.busy && shell.playback.controller != null,
                                        modifier = Modifier.heightIn(min = 48.dp)) { Text("播放预览") }
                                }
                            }
                            else -> {
                                Text("站点会记录访问，打开或预览可能消耗分享次数。")
                                Button(state::inspect, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(if (state.error == null) "打开分享" else "重新打开")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 密码不进入保存状态。横屏优先同行展示验证按钮，键盘提交和点按均清空密码并收起输入法。 */
@Composable
private fun SharePassword(state: ShareState) {
    val secret = remember { TextFieldState() }
    val focus = LocalFocusManager.current
    val short = isShortLandscape()
    fun submit() {
        if (state.busy || secret.text.isEmpty()) return
        focus.clearFocus()
        state.unlock(secret.text.toString())
        secret.clearText()
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        OutlinedSecureTextField(secret, if (short) Modifier.weight(1f) else Modifier.fillMaxWidth(), enabled = !state.busy,
            label = { Text("分享密码") }, textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = { submit() })
        Button(::submit, enabled = !state.busy && secret.text.isNotEmpty(),
            modifier = Modifier.heightIn(min = 48.dp)) { Text("验证密码") }
    }
}

/** 共享目录不提供普通资源的更多菜单，避免错用登录态解析分享相对路径。 */
@Composable
private fun ShareRows(state: ShareState, dir: ShareDirectory) {
    val rows = dir.page.rows
    LazyColumn(Modifier.fillMaxSize(), state = dir.scroll, contentPadding = PaddingValues(vertical = 8.dp)) {
        if (rows.isEmpty() && dir.page.next == null) item { Label("此目录为空") }
        itemsIndexed(rows, key = { _, row -> row.path }) { index, row ->
            val icon = when (row.kind) {
                MediaType.FOLDER -> Icons.Rounded.Folder
                MediaType.AUDIO -> Icons.Rounded.MusicNote
                MediaType.VIDEO, MediaType.HLS -> Icons.Rounded.Movie
                null -> Icons.Rounded.Description
            }
            Row(Modifier.fillMaxWidth().resourceGroup(index, rows.size).rowPress { state.select(row) }
                .heightIn(min = ResourceListStyle.rowHeight).padding(horizontal = ResourceListStyle.groupInset),
                horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap),
                verticalAlignment = Alignment.CenterVertically) {
                ResourcePlaceholder(icon)
                ResourceTitle(row.name, Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    Modifier.size(ResourceListStyle.action), tint = colors.onSurfaceVariant)
            }
        }
        if (dir.page.next != null) item {
            TextButton(state::more, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) { Text("加载更多") }
        }
    }
}

/** 控件仅在服务切换到临时媒体之后绑定，避免误操作原有队列。 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Preview(shell: Shell) {
    val live = shell.playback
    val controller = live.controller
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            controller == null || live.path != PREVIEW_ID -> CircularProgressIndicator()
            live.error != null -> Text(live.error, color = colors.error)
            else -> AndroidView(factory = { context ->
                PlayerView(context).apply {
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                }
            }, modifier = Modifier.fillMaxSize(), onReset = null, onRelease = { it.player = null },
                update = {
                    it.controllerShowTimeoutMs = if (live.videoReady) 3000 else 0
                    if (it.player !== controller) it.player = controller
                })
        }
    }
}
