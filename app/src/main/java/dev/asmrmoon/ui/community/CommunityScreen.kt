package dev.asmrmoon.ui.community

import android.text.Html
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.data.repository.Discussion
import dev.asmrmoon.data.repository.Feed
import dev.asmrmoon.data.repository.communityFeeds
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.rows
import dev.asmrmoon.data.repository.text
import dev.asmrmoon.model.Comment
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*

private fun plain(html: String?) = Html.fromHtml(html.orEmpty(), Html.FROM_HTML_MODE_COMPACT).toString().trim()
private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonObject.summary(): String {
    val body = obj("comment") ?: obj("user") ?: this
    val name = body.obj("author")?.text("name") ?: body.text("name", "username", "display_name")
    return listOfNotNull(obj("page")?.text("title", "key"), name, text("title", "type"),
        body.text("html", "content", "body", "message", "text", "bio")?.let(::plain),
        text("tier_name", "tier_name_zh"), body.text("created_at")?.take(10)).distinct().joinToString("\n")
        .ifBlank { "暂无可显示的资料" }
}

@Composable
internal fun Community(chat: CommentRepository, inbox: InboxState, openInbox: () -> Unit, close: () -> Unit) {
    var feed by remember { mutableStateOf(Feed.MINE) }
    var rows by remember { mutableStateOf<List<String>>(emptyList()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val unread by inbox.count.collectAsState()
    var profile by remember(chat, retry) { mutableStateOf<Result<JsonObject>?>(null) }
    var recentDenied by remember(chat, retry) { mutableStateOf(false) }
    val feeds = remember(profile, recentDenied) { communityFeeds(profile?.getOrNull()?.takeUnless { recentDenied }) }
    // 1、独立读取社区身份，普通分区不等待资料请求。下拉刷新时重新核验权限。
    LaunchedEffect(chat, retry) {
        profile = try {
            Result.success(chat.feed(Feed.PROFILE, null))
        } catch (e: Exception) {
            ensureActive()
            Result.failure(e)
        }
    }
    // 2、资料页复用身份请求，最近评论须等待本轮核验成功。
    val identity = if (feed == Feed.PROFILE || feed == Feed.RECENT) profile else null
    LaunchedEffect(feed, cursor, retry, identity) {
        busy = true
        if (feed == Feed.RECENT && feed !in feeds) {
            rows = emptyList()
            more = null
            if (identity != null) {
                cursor = null
                feed = Feed.MINE
            }
            return@LaunchedEffect
        }
        if (feed == Feed.PROFILE && identity == null) return@LaunchedEffect
        if (error != null) chat.clear()
        error = null

        try {
            val result = if (feed == Feed.PROFILE) checkNotNull(identity).getOrThrow() else chat.feed(feed, cursor)
            val next = when (feed) {
                Feed.PROFILE -> listOf(result.summary())
                Feed.EMAIL -> {
                    val categories = result.get("categories")
                    if (categories?.isJsonArray == true) categories.asJsonArray.filter { it.isJsonPrimitive }
                        .map { mapOf("reply" to "回复", "mention" to "提及", "moderation" to "审核", "system" to "系统")[it.asString] ?: it.asString }
                    else emptyList()
                }
                else -> result.rows("items", "blocks", "notifications").map { it.summary() }
            }
            rows = if (cursor == null) next else rows + next
            more = result.text("next_cursor")?.takeIf { it != cursor }
        } catch (e: Exception) {
            ensureActive()
            val forbidden = (e is retrofit2.HttpException && e.code() == 403) || (e is SiteError && e.status == 403)
            // 3、服务端已撤销权限时，立即隐藏入口并清除管理员列表。
            if (feed == Feed.RECENT && forbidden) {
                recentDenied = true
                rows = emptyList()
                more = null
                cursor = null
                feed = Feed.MINE
                return@LaunchedEffect
            }
            error = if (forbidden)
                "站点暂不允许查看「${feed.title}」（HTTP 403）" else describe(e)
        } finally { busy = false }
    }
    FullPage(close, "我的社区" + (unread?.let { " · $it 未读" } ?: "")) {
            Column {
                feeds.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { f -> FilterChip(feed == f, {
                            if (f == Feed.NOTICES) openInbox()
                            else if (feed != f) { cursor = null; more = null; rows = emptyList(); feed = f }
                        }, { Text(f.title) }) }
                    }
                }
                RefreshArea(busy && cursor == null, { cursor = null; retry++ }) {
                key(feed) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(rows) { Text(it, Modifier.padding(vertical = 12.dp)); HorizontalDivider() }
                        item {
                            when {
                                busy -> LinearProgressIndicator()
                                error != null -> RetryHint(error.orEmpty())
                                more != null -> TextButton({ cursor = more }) { Text("加载更多") }
                                rows.isEmpty() -> Text("暂无记录", Modifier.padding(vertical = 14.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Comments(chat: CommentRepository, path: String, signedIn: Boolean, focusId: Long?, close: () -> Unit) {
    var session by remember { mutableStateOf<Discussion?>(null) }
    var rows by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var parents by remember { mutableStateOf<List<Comment>>(emptyList()) }
    val parent = parents.lastOrNull()
    var cursor by remember { mutableStateOf<String?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var hot by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Comment?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun reload() { cursor = null; refresh++ }
    var previousThread by remember { mutableStateOf<Pair<Long?, Boolean>?>(null) }
    fun inspect(block: suspend () -> String) {
        scope.launch {
            try { info = block() } catch (e: Exception) { ensureActive(); info = describe(e) }
        }
    }
    LaunchedEffect(path, parent, cursor, hot, refresh) {
        loading = true
        error = null
        val thread = parent?.id to hot
        if (thread != previousThread) { rows = emptyList(); next = null; previousThread = thread }
        try {
            val discussion = if (cursor != null && session != null) session!! else chat.discussion(path, force = refresh > 0)
            session = discussion
            val result = discussion.list(parent?.id, cursor, hot)
            rows = ((if (cursor == null) emptyList() else rows) + result.items.orEmpty()).distinctBy { it.id }
            next = result.next_cursor?.takeIf { !it.isNullOrBlank() && it != cursor }
        } catch (e: Exception) { ensureActive(); session = null; chat.clear(); error = describe(e) }
        finally { loading = false }
    }
    val current = session
    // 消息可指向深层回复，直接读取上下文，避免遍历整页评论。
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(current, focusId) {
        if (current != null && focusId != null && !focused) {
            focused = true
            inspect {
                val context = current.context(focusId)
                (context.ancestors.orEmpty() + listOfNotNull(context.focus)).joinToString("\n\n") {
                    "${it.author?.name.orEmpty()} · ${plain(it.html)}"
                }.ifBlank { "原评论已不可用" }
            }
        }
    }
    val writable = signedIn && current != null && current.rights.writable(current.enabled) && error == null && !loading
    if (action.isNotEmpty() && current != null) {
        Editor(current, action, target, { action = "" }, { action = ""; reload() })
    }
    info?.let { message ->
        AlertDialog(onDismissRequest = { info = null }, text = { LazyColumn { item { Text(message) } } },
            confirmButton = { TextButton({ info = null }) { Text("关闭") } })
    }
    fun back() {
        if (parent == null) close() else { parents = parents.dropLast(1); reload() }
    }
    androidx.activity.compose.BackHandler(parent != null, ::back)
    FullPage(::back, if (parent != null) "回复" else "评论 · ${current?.rights?.comment_count ?: "…"}",
        actions = {
            if (writable) TextButton({ target = parent; action = if (parent == null) "发表" else "回复" }) { Text("写评论") }
        }) {
        Column {
            if (current != null && !writable && !loading) Text(when {
                !current.enabled -> "站点已关闭评论，历史内容仅供查看"
                current.rights.closed -> "此页已关闭评论"
                !signedIn -> "登录后查看发言权限"
                current.rights.admin_only -> "仅管理员可评论"
                else -> "当前账号暂无发言权限"
            }, color = MaterialTheme.colorScheme.secondary)
            if (parent == null) Row {
                TextButton({ hot = !hot; reload() }) { Text(if (hot) "热门 · 切换最新" else "最新 · 切换热门") }

            } else Text(plain(parent.html), maxLines = 3)
            RefreshArea(loading && cursor == null, ::reload) {
            key(parent, hot) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(rows, key = { it.id }) { item ->
                        var menu by remember { mutableStateOf(false) }
                        val uuid = item.author?.uuid
                        TextButton({
                            if (!uuid.isNullOrBlank() && current != null) inspect { current.card(uuid).summary() }
                        }, enabled = signedIn && !uuid.isNullOrBlank()) {
                            Text((item.author?.name ?: "匿名") + " · " + item.created_at.orEmpty().take(10))
                        }
                        Text(plain(item.html).ifBlank { "［图片或表情］" })
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if (item.reply_count > 0) TextButton({
                                parents = parents + item; reload()
                            }) { Text("${item.reply_count} 条回复") }
                            if (writable) TextButton({ target = item; action = "回复" }) { Text("回复") }
                            Box {
                                TextButton({ menu = true }) { Text("更多 · ${item.up} 赞") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("查看上下文") }, {
                                        menu = false
                                        if (current != null) inspect {
                                            val result = current.context(item.id)
                                            (result.ancestors.orEmpty() + listOfNotNull(result.focus)).joinToString("\n\n") {
                                                "${it.author?.name.orEmpty()} · ${plain(it.html)}"
                                            }.ifBlank { "暂无上下文" }
                                        }
                                    })
                                    if (writable) (listOf("赞", "踩", "举报") + if (item.can?.delete == true) listOf("删除") else emptyList())
                                        .forEach { label -> DropdownMenuItem({ Text(label) }, {
                                            menu = false; target = item; action = label
                                        }) }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                    item {
                        when {
                            loading -> LinearProgressIndicator()
                            error != null -> RetryHint(error.orEmpty())
                            next != null -> TextButton({ cursor = next }) { Text("加载更多") }
                            rows.isEmpty() -> Text("暂无评论")
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun Editor(session: Discussion, action: String, target: Comment?, close: () -> Unit, done: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var emoji by remember { mutableStateOf<List<String>>(emptyList()) }
    val input = action in listOf("发表", "回复", "举报")
    val scope = rememberCoroutineScope()
    val undo = action == "赞" && target?.my_vote == 1 || action == "踩" && target?.my_vote == -1
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(if (undo) "取消$action" else action) },
        text = {
            Column {
                target?.let { Text(plain(it.html), maxLines = 3) }
                if (input) OutlinedTextField(text, { text = it }, enabled = !busy,
                    label = { Text(if (action == "举报") "举报原因" else "评论内容") }, maxLines = 5)
                if (input && action != "举报") {
                    TextButton({ scope.launch {
                        try {
                            emoji = session.emoji().rows("groups").filter { it.text("type") == "text" }
                                .flatMap { it.rows("items") }.mapNotNull { it.text("value") }
                        } catch (e: Exception) { ensureActive(); error = describe(e) }
                    } }) { Text("文字表情") }
                    LazyRow { items(emoji) { face -> TextButton({ text += face }) { Text(face) } } }
                }
                error?.let { Text(it) }
            }
        }, confirmButton = {
            Button(enabled = !busy && (!input || text.isNotBlank()), onClick = {
                busy = true
                scope.launch {
                    try { session.change(action, target, text); done() }
                    catch (e: Exception) { ensureActive(); error = describe(e); busy = false }
                }
            }) { Text(if (busy) "提交中" else "确认") }
        }, dismissButton = { TextButton(close, enabled = !busy) { Text("取消") } })
}
