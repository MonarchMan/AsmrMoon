package dev.asmrmoon.ui.community

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.repository.Notice
import dev.asmrmoon.data.repository.ReadTarget
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.media
import dev.asmrmoon.util.modifiedDate
import kotlinx.coroutines.*

/** 两个账号入口共用角标，未知和零均不显示。 */
@Composable
internal fun InboxBell(shell: Shell) {
    val count by shell.vm.inbox.count.collectAsStateWithLifecycle()
    IconButton({ shell.ui.inbox = true }) {
        BadgedBox(badge = {
            count?.takeIf { it > 0 }?.let { Badge { Text(if (it > 99) "99+" else it.toString()) } }
        }) { Icon(Icons.Rounded.NotificationsNone, "消息通知") }
    }
}

/** 通知列表仅在点击具体消息或确认全部已读后写回站点。 */
@Composable
internal fun InboxScreen(shell: Shell, user: String) {
    val vm = shell.vm
    val scope = rememberCoroutineScope()
    val count by vm.inbox.count.collectAsStateWithLifecycle()
    var only by remember { mutableStateOf(false) }
    var rows by remember(only) { mutableStateOf<List<Notice>>(emptyList()) }
    var cursor by remember(only) { mutableStateOf<String?>(null) }
    var next by remember(only) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun refresh() { cursor = null; retry++ }
    LaunchedEffect(only, cursor, retry) {
        loading = true
        error = null
        if (cursor == null) launch { vm.inbox.refresh(user) }
        try {
            val result = vm.chat.inbox(cursor, only)
            rows = ((if (cursor == null) emptyList() else rows) + result.items).distinctBy { it.id.asString }
            next = result.cursor
        } catch (e: Exception) {
            ensureActive()
            error = describe(e)
        } finally { loading = false }
    }

    fun open(item: Notice) {
        val path = item.path ?: return
        if (item.commentId != null) {
            shell.ui.commentId = item.commentId
            shell.ui.discussion = path
        } else {
            val entry = media(path) ?: MediaEntry(path, MediaType.FOLDER)
            shell.details(entry, listOf(entry))
        }
    }

    fun mark(target: ReadTarget, item: Notice? = null) {
        if (loading || saving) return
        saving = true
        scope.launch {
            try {
                vm.inbox.read(user, target)
                rows = rows.map { if (target == ReadTarget.All || it.id == item?.id) it.copy(read = true) else it }
                    .filterNot { only && it.read }
                if (target == ReadTarget.All && only) next = null
                error = null
                item?.let(::open)
            } catch (e: Exception) {
                ensureActive()
                error = "未能标为已读，请下拉刷新后重试"
            } finally { saving = false }
        }
    }

    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("全部标为已读？") },
        text = { Text("所有设备上的社区消息都会同步为已读。") },
        confirmButton = { TextButton({ confirm = false; mark(ReadTarget.All) }) { Text("全部已读") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })

    FullPage({ shell.ui.inbox = false }, "消息通知", actions = {
        TextButton({ confirm = true }, enabled = !loading && !saving && ((count ?: 0) > 0 || rows.any { !it.read })) {
            Text("全部已读")
        }
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(!only, { only = false }, { Text("全部") }, enabled = !saving)
            FilterChip(only, { only = true }, { Text(count?.let { "未读 · $it" } ?: "未读") }, enabled = !saving)
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        RefreshArea(loading && cursor == null, { if (!saving && !loading) refresh() }) {
            key(only) {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    error?.let { item { RetryHint(it) } }
                    if (!loading && rows.isEmpty() && error == null) item {
                        Column(Modifier.fillMaxWidth().padding(top = 88.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.NotificationsNone, null, Modifier.size(40.dp), tint = colors.primary)
                            Spacer(Modifier.height(12.dp))
                            Text(if (only) "暂无未读消息" else "暂无消息")
                        }
                    }
                    items(rows, key = { it.id.asString }) { item ->
                        NoticeRow(item, !loading && !saving) {
                            if (item.read) open(item) else mark(ReadTarget.One(item.id), item)
                        }
                    }
                    if (next != null) item {
                        TextButton({ cursor = next }, enabled = !saving && !loading, modifier = Modifier.fillMaxWidth()) {
                            Text(if (loading) "正在加载" else "加载更多")
                        }
                    }
                }
            }
        }
    }
}

/** 分类、来源和未读标记独立展示，缺少作品信息的系统消息仍可阅读。 */
@Composable
private fun NoticeRow(item: Notice, enabled: Boolean, click: () -> Unit) {
    val (title, icon) = when (item.kind) {
        "reply" -> "回复了你" to Icons.AutoMirrored.Rounded.Reply
        "mention" -> "提到了你" to Icons.Rounded.AlternateEmail
        "moderation" -> "审核通知" to Icons.Rounded.VerifiedUser
        else -> "系统通知" to Icons.Rounded.NotificationsNone
    }
    val tint by androidx.compose.animation.animateColorAsState(
        if (item.read) colors.surface else dev.asmrmoon.ui.theme.selectedSurface(colors.surface),
        androidx.compose.animation.core.tween(200), label = "消息已读")
    Surface(shape = MaterialTheme.shapes.large, color = tint) {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled && (!item.read || item.path != null), onClick = click)
            .padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = colors.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(listOfNotNull(item.actor, title).joinToString(" "), style = MaterialTheme.typography.titleSmall)
                item.title?.let { Label(it, lines = 2) }
                item.excerpt?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                modifiedDate(item.time)?.let { Label(it) }
            }
            if (!item.read) Text("未读", color = colors.primary, style = MaterialTheme.typography.labelSmall)
        }
    }
}
