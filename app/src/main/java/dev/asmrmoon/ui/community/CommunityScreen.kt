package dev.asmrmoon.ui.community

import android.text.Html
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import dev.asmrmoon.data.repository.preferences
import dev.asmrmoon.data.repository.notificationKinds
import dev.asmrmoon.data.repository.validUser
import dev.asmrmoon.data.repository.withNotificationPreferences
import dev.asmrmoon.domain.resourceUrl
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import dev.asmrmoon.data.repository.chatImage
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.TierIcon
import dev.asmrmoon.ui.components.compactSearch
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*

/** 评论摘要和正文共享纯文本转换，图片地址另经站点域名校验。 */
internal fun plain(html: String?) = Html.fromHtml(html.orEmpty(), Html.FROM_HTML_MODE_COMPACT).toString().trim()

internal val imageTag = Regex("""<img\b[^>]*?\bsrc=["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)

private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

/** 资料卡和社区摘要只采用用户本身的等级，忽略机器人及不完整的非数字标识。 */
private fun JsonObject.userTier(): Int? {
    val kind = text("kind")
    return if (kind == null || kind == "user") text("tier")?.toIntOrNull() else null
}

private fun JsonObject.summary(): String {
    val body = obj("comment") ?: obj("user") ?: this
    val name = body.obj("author")?.text("name") ?: body.text("name", "username", "display_name")
    return listOfNotNull(obj("page")?.text("title", "key"), name, text("title", "type"),
        body.text("html", "content", "body", "message", "text", "bio")?.let(::plain),
        text("tier_name", "tier_name_zh"), body.text("created_at")?.take(10)).distinct().joinToString("\n")
        .ifBlank { "暂无可显示的资料" }
}

/** 用原始项目的标识定位操作，不从渲染后的评论内容反推地址。 */
@Composable
internal fun Community(chat: CommentRepository, inbox: InboxState, openInbox: () -> Unit,
    context: (String, Long) -> Unit, close: () -> Unit) {
    var feed by rememberSaveable { mutableStateOf(Feed.MINE) }
    var query by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<JsonObject?>(null) }
    var prefs by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var canDelete by remember { mutableStateOf(false) }
    val unread by inbox.count.collectAsState()
    var profile by remember(chat, retry) { mutableStateOf<Result<JsonObject>?>(null) }
    var recentDenied by remember(chat, retry) { mutableStateOf(false) }
    val feeds = remember(profile, recentDenied) { communityFeeds(profile?.getOrNull()?.takeUnless { recentDenied }) }
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    // 1、管理员身份与站点开关分别核验，读取失败时仍可浏览普通列表。
    LaunchedEffect(chat, retry) {
        profile = try { Result.success(chat.feed(Feed.PROFILE, null)) }
        catch (e: Exception) { ensureActive(); Result.failure(e) }
    }
    LaunchedEffect(chat, retry) {
        canDelete = try { chat.commentsEnabled() } catch (_: Exception) { ensureActive(); false }
    }
    val identity = if (feed == Feed.PROFILE || feed == Feed.RECENT) profile else null
    // 2、关键字变化从第一页加载，输入期间合并请求，旧协程不能回填新结果。
    LaunchedEffect(feed, cursor, retry, identity, query) {
        busy = true
        if (feed == Feed.RECENT && feed !in feeds) {
            rows = emptyList()
            more = null
            if (identity != null) { cursor = null; feed = Feed.MINE }
            return@LaunchedEffect
        }
        if (feed == Feed.PROFILE && identity == null) return@LaunchedEffect
        if (error != null) chat.clear()
        error = null
        try {
            if (feed == Feed.MINE && cursor == null && query.isNotEmpty()) delay(320)
            val result = if (feed == Feed.PROFILE) checkNotNull(identity).getOrThrow() else chat.feed(feed, cursor, query)
            ensureActive()
            prefs = when (feed) {
                Feed.PROFILE -> result.obj("settings")?.obj("notify")
                Feed.EMAIL -> result.obj("categories")
                else -> null
            }?.preferences().orEmpty()
            val next = if (feed == Feed.PROFILE) listOf(result) else result.rows("items", "blocks", "notifications")
            rows = if (cursor == null) next else rows + next
            more = result.text("next_cursor")?.takeIf { it != cursor }
        } catch (e: Exception) {
            ensureActive()
            val forbidden = (e is retrofit2.HttpException && e.code() == 403) || (e is SiteError && e.status == 403)
            if (feed == Feed.RECENT && forbidden) {
                recentDenied = true
                rows = emptyList()
                more = null
                cursor = null
                feed = Feed.MINE
                return@LaunchedEffect
            }
            error = if (forbidden) "站点暂不允许查看「${feed.title}」（HTTP 403）" else describe(e)
        } finally { busy = false }
    }

    var menu by remember { mutableStateOf(false) }
    fun reset() { cursor = null; more = null; rows = emptyList(); prefs = emptyMap(); scroll.requestScrollToItem(0) }
    fun select(next: Feed) {
        menu = false
        if (!writing && next != feed) { reset(); feed = next }
    }
    fun save(action: suspend () -> Unit) {
        if (writing || busy) return
        writing = true
        error = null
        scope.launch {
            try { action() }
            catch (e: Exception) { ensureActive(); error = describe(e) }
            finally { writing = false }
        }
    }
    // 3、写入只在确认后进行。失败时保留当前列表和开关原值。
    pending?.let { row ->
        val remove = feed == Feed.MINE
        FormDialog(onDismissRequest = { pending = null }, title = { Text(if (remove) "删除这条评论？" else "解除屏蔽？") },
            text = { Text(row.summary(), maxLines = 4) }, dismissButton = { TextButton({ pending = null }) { Text("取消") } },
            confirmButton = { TextButton({
                pending = null
                save {
                    if (remove) {
                        val id = requireNotNull(row.obj("comment")?.text("id")?.toLongOrNull())
                        chat.deleteMine(id)
                        cursor = null
                        retry++
                    } else {
                        chat.unblock(requireNotNull(row.obj("user")?.text("uuid")))
                        rows = rows.filterNot { it === row }
                    }
                }
            }) { Text("确认") } })
    }
    // 4、横屏键盘弹出时让标题和标签暂时让位。输入框保持原组合位置，查询与焦点不丢失。
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val typing = compactSearch(focused && feed == Feed.MINE)
    FullPage(close, "我的社区", hideHeader = typing, actions = {
        Box {
            TextButton({ menu = true }, enabled = !writing) { Text("社区设置") }
            DropdownMenu(menu, { menu = false }) {
                for (option in listOf(Feed.PROFILE, Feed.BLOCKS, Feed.EMAIL)) {
                    DropdownMenuItem({ Text(if (option == Feed.PROFILE) "资料与站内通知" else option.title) }, { select(option) })
                }
                if (Feed.RECENT in feeds) {
                    HorizontalDivider()
                    DropdownMenuItem({ Text("管理 · 最近评论") }, { select(Feed.RECENT) })
                }
            }
        }
    }) {
        Column {
            if (!typing) FlowRow(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton({ select(Feed.MINE) }, enabled = !writing, colors = ButtonDefaults.textButtonColors(
                    containerColor = if (feed == Feed.MINE) MaterialTheme.colorScheme.surfaceVariant
                        else MaterialTheme.colorScheme.surface)) { Text("我的评论") }
                TextButton(openInbox, enabled = !writing) {
                    Text(unread?.takeIf { it > 0 }?.let { "消息通知 · $it" } ?: "消息通知")
                }
            }
            if (feed == Feed.MINE) OutlinedTextField(query, { query = it; reset() },
                Modifier.fillMaxWidth().padding(vertical = if (typing) 0.dp else 8.dp).onFocusChanged { focused = it.isFocused },
                singleLine = true, enabled = !writing, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                shape = RoundedCornerShape(16.dp), placeholder = { Text("搜索我的评论") })
            else Text(feed.title, Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
            if (writing) LinearProgressIndicator(Modifier.fillMaxWidth())
            RefreshArea(busy && cursor == null, { if (!writing) { cursor = null; retry++ } }) {
                LazyColumn(Modifier.fillMaxSize(), state = scroll) {
                    error?.let { message -> item { RetryHint(message) } }
                    items(rows) { row ->
                        val user = row.obj("user")
                        val comment = row.obj("comment")
                        val page = row.obj("page")?.text("key")?.takeIf { resourceUrl(it) != null }
                        val id = comment?.text("id")?.toLongOrNull()?.takeIf { it > 0 }
                        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val identity = comment?.obj("author") ?: user ?: row
                            TierIcon(identity.userTier(), describe = true)
                            Text(row.summary())
                        }
                        Row {
                            if (feed == Feed.BLOCKS && user?.text("kind") == "user" && validUser(user.text("uuid").orEmpty()))
                                TextButton({ pending = row }, enabled = !writing && !busy) { Text("解除屏蔽") }
                            if (page != null && id != null) TextButton({ context(page, id) }) { Text("查看原讨论") }
                            if (feed == Feed.MINE && canDelete && id != null && comment.text("status") != "deleted")
                                TextButton({ pending = row }, enabled = !writing && !busy) { Text("删除评论") }
                        }
                        HorizontalDivider()
                    }
                    if (feed == Feed.PROFILE && prefs.isNotEmpty()) item { Text("站内通知", Modifier.padding(top = 16.dp)) }
                    items(prefs.keys.toList()) { key ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(notificationKinds.getValue(key), Modifier.weight(1f))
                            Switch(prefs[key] == true, { value ->
                                save {
                                    val email = feed == Feed.EMAIL
                                    val saved = chat.preference(email, key, value)
                                    prefs = prefs + saved
                                    // 切回资料页会复用当前个人资料，站内开关需同步写入这份快照。
                                    if (!email) profile = profile?.map { it.withNotificationPreferences(saved) }
                                }
                            }, enabled = !writing && !busy)
                        }
                    }
                    item {
                        when {
                            busy -> if (cursor != null) LinearProgressIndicator()
                            error != null -> Unit
                            more != null -> TextButton({ cursor = more }, enabled = !writing) { Text("加载更多") }
                            rows.isEmpty() && prefs.isEmpty() -> Text("暂无记录", Modifier.padding(vertical = 14.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 上下文独立加载、刷新与关闭。目标置顶，后面按原顺序显示上文，分页失败不影响定位。 */
@Composable
internal fun CommentContext(chat: CommentRepository, path: String, session: Discussion, id: Long,
    renewed: (Discussion) -> Unit, close: () -> Unit) {
    var result by remember { mutableStateOf<dev.asmrmoon.data.remote.dto.ThreadContext?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    LaunchedEffect(attempt) {
        busy = true
        failure = null
        try {
            // 刷新时同步最新页面权限，关闭定位面板后不能继续沿用过期的发言资格。
            val active = if (attempt == 0 && session.valid()) session else chat.discussion(path, force = true).also(renewed)
            result = active.context(id)
        } catch (e: Exception) {
            ensureActive()
            val code = (e as? SiteError)?.status ?: (e as? retrofit2.HttpException)?.code()
            if (code in listOf(401, 403, 404)) result = null
            failure = if (code == 404) "原评论已不可用" else describe(e)
        } finally { busy = false }
    }
    AlertDialog(onDismissRequest = close, title = { Text("评论上下文") },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                RefreshArea(busy, { attempt++ }) {
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        failure?.let { message -> item { RetryHint(message) } }
                        result?.focus?.let { focus ->
                            item {
                                Surface(shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f)) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                        ProvideTextStyle(MaterialTheme.typography.titleSmall) { CommentAuthor(focus) }
                                        CommentBody(focus.html)
                                    }
                                }
                            }
                        }
                        val parents = result?.ancestors.orEmpty()
                        if (parents.isNotEmpty()) item { Text("上文", style = MaterialTheme.typography.titleSmall) }
                        items(parents) { row ->
                            ProvideTextStyle(MaterialTheme.typography.labelMedium) { CommentAuthor(row) }
                            CommentBody(row.html)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(close) { Text("关闭") } })
}

/** 作者名与等级在评论、回复和上下文中共用同一布局。长用户名给图标和日期留出空间。 */
@Composable
private fun CommentAuthor(comment: Comment, showDate: Boolean = false) {
    val author = comment.author
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        NameText(author?.name ?: "匿名", Modifier.weight(1f, fill = false))
        if (author?.kind == null || author.kind == "user") TierIcon(author?.tier, 16.dp, describe = true)
        if (showDate) comment.created_at?.take(10)?.takeIf(String::isNotBlank)?.let { Text("· $it") }
    }
}

/** 图片和表情按正文出现顺序渲染，不执行站点 HTML 中的脚本。 */
@Composable
internal fun CommentBody(html: String?) {
    val source = html.orEmpty().take(32000)
    val images = remember(source) { imageTag.findAll(source).take(16).toList() }
    var cursor = 0
    for (match in images) {
        val preceding = plain(source.substring(cursor, match.range.first))
        if (preceding.isNotEmpty()) Text(preceding)
        val face = match.value.contains("atk-emoticon")
        val url = chatImage(match.groupValues[1])
        if (url == null) Text("［图片］") else AsyncImage(url, if (face) "图片表情" else "评论图片",
            if (face) Modifier.size(48.dp) else Modifier.fillMaxWidth().heightIn(max = 256.dp))
        cursor = match.range.last + 1
    }
    val tail = plain(source.substring(cursor))
    if (tail.isNotEmpty()) Text(tail)
}

/** 仅对有效普通用户开放屏蔽，先确认再提交。 */
@Composable
internal fun UserCard(session: Discussion, uuid: String, close: () -> Unit, changed: () -> Unit) {
    var data by remember(uuid) { mutableStateOf<JsonObject?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(uuid) {
        try { data = session.card(uuid) }
        catch (e: Exception) { ensureActive(); error = describe(e) }
    }
    val user = data?.obj("user")
    val blocked = data?.text("blocked") == "true"
    val label = if (blocked) "解除屏蔽" else "屏蔽用户"
    FormDialog(onDismissRequest = { if (!saving) close() }, title = { NameText(user?.text("name") ?: "用户资料") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (data == null && error == null) LinearProgressIndicator()
                chatImage(user?.text("pic"))?.let { AsyncImage(it, "用户头像", Modifier.size(64.dp)) }
                user?.userTier()?.takeIf { it > 0 }?.let { level ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TierIcon(level, 20.dp)
                        Text("Lv.$level")
                    }
                }
                if (user == null) data?.let { Text(it.summary()) }
                if (confirm) Text(if (blocked) "恢复显示这位用户的评论？" else "屏蔽后将隐藏这位用户的评论。")
                error?.let { Text(it) }
            }
        }, dismissButton = { TextButton(close, enabled = !saving) { Text("关闭") } },
        confirmButton = {
            if (user?.text("kind") == "user" && user.text("uuid") == uuid && data?.text("is_self", "self") != "true")
                TextButton({
                    if (!confirm) confirm = true else {
                        saving = true
                        scope.launch {
                            try { session.setBlocked(uuid, !blocked); changed() }
                            catch (e: Exception) { ensureActive(); error = describe(e); saving = false }
                        }
                    }
                }, enabled = !saving) { Text(if (confirm) "确认" else label) }
        })
}
