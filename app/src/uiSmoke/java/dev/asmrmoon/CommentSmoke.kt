package dev.asmrmoon

import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.domain.ReplyPage
import dev.asmrmoon.model.CommentOrder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

/** 写入验收只允许固定文字，站点替身拒绝其他内容或错误的回复对象。 */
const val COMMENT_DRAFT = "窗边的雨声很动听"

/** 仅在独立评论用例启用。手写站点字段，避免用同一套模型序列化和反序列化掩盖字段拼写错误。 */
internal class CommentFixture(private val writable: Boolean = false, private val failSecondPage: Boolean = false) {
    val path = "/回归目录"
    val requests = CopyOnWriteArrayList<String>()

    /** 多楼并存，第一楼的预览与完整首页重叠，第四条直接回复同时包含长文和站点配图。 */
    private data class Row(val id: Int, val parent: Int?, val text: String)

    private val rows = CopyOnWriteArrayList(listOf(
        Row(100, null, "雨声很轻"),
        Row(101, 100, "适合夜晚"),
        Row(102, 100, "也喜欢这一段"),
        Row(201, 101, "二级回复"),
        Row(301, 201, "三级回复"),
        Row(400, null, "另一楼"),
        Row(401, 400, "另一楼的回复"),
        Row(500, null, "暂无跟帖的留言"),
    ) + (3..12).map { number ->
        val extra = if (number == 4) "雨落在窗边。".repeat(45) +
            """<img src="https://asmrmoon.com/sample.png">""" else ""
        Row(100 + number, 100, "第${number}条回复$extra")
    })

    /** 父链从根到直接父项，和定位接口返回的 ancestors 保持一致。 */
    private fun Row.ancestors(): List<Row> =
        generateSequence(this) { item -> rows.find { it.id == item.parent } }.drop(1).toList().asReversed()

    /** 页首最多预览两条直接回复，回复接口深度为一，不在单次响应中展开整棵树。 */
    private fun Row.json(preview: Boolean = false): JSONObject {
        val chain = ancestors()
        val direct = rows.filter { it.parent == id }
        val shown = if (preview) direct.take(2) else emptyList()
        return JSONObject().apply {
            put("id", id)
            put("parent_id", parent)
            put("root_id", chain.firstOrNull()?.id ?: id)
            put("depth", chain.size)
            put("author", JSONObject().put("uuid", "guest$id").put("name", "听众$id").put("tier", 1))
            put("html", "<p>$text</p>")
            put("created_at", "2026-01-01T12:00:00Z")
            put("reply_count", direct.size)
            put("descendant_count", rows.count { this@json in it.ancestors() })
            put("more_children", direct.size - shown.size)
            if (shown.isNotEmpty()) put("children", JSONArray(shown.map { it.json() }))
            if (parent != null) put("reply_to", JSONObject().put("id", parent).put("name", "听众$parent"))
        }
    }

    /** 前一次失败不写入数据，第二次返回站点格式的完整新回复；不给非验收目标提供写接口。 */
    private fun publish(request: Request): String {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        val payload = JSONObject(buffer.readUtf8())
        if (payload.optInt("parent_id") != 101 || payload.optString("content") != COMMENT_DRAFT)
            throw IOException("回复对象或草稿不匹配")
        requests.add("post:101")
        if (requests.count { it == "post:101" } == 1) throw java.net.SocketTimeoutException()
        val published = Row(601, 101, COMMENT_DRAFT)
        rows.addIfAbsent(published)
        return JSONObject().put("comment", published.json()).toString()
    }

    /** 校验站点请求约定，计数只保存排序、父编号和固定分页位置，不收集鉴权信息。 */
    fun respond(request: Request): String? {
        val url = request.url
        val endpoint = url.encodedPath
        when (endpoint) {
            "/api/public/settings" -> return """{"comment_provider":"moonchat","comment_enabled":"$writable"}"""
            "/api/moonchat/ticket" -> return """{"ticket":"fixture","expires_at":4096000000}"""
        }
        if (endpoint != "/api/v1/page" && !endpoint.startsWith("/api/v1/comments")) return null
        if (url.host != "moonchat.asmrmoon.com" || request.header("Authorization") != "Bearer fixture")
            throw IOException("评论验收请求不符合预期")
        if (writable && endpoint == "/api/v1/comments" && request.method == "POST") return publish(request)
        if (request.method != "GET") throw IOException("不支持的评论操作")
        if (endpoint == "/api/v1/page") {
            requests.add("page")
            return """{"can_comment":true,"comment_count":${rows.size},"settings":{"allow_images":true}}"""
        }
        val cursor = url.queryParameter("cursor")
        val sort = url.queryParameter("sort")
        if (endpoint == "/api/v1/comments") {
            if (cursor != null || url.queryParameter("limit") != "20") throw IOException("评论分页参数不匹配")
            requests.add("roots:$sort")
            val roots = rows.filter { it.parent == null }
            val ordered = if (sort == "top") roots.reversed() else roots
            return JSONObject().put("items", JSONArray(ordered.map { it.json(preview = true) })).toString()
        }
        val parent = url.pathSegments.getOrNull(3)?.toIntOrNull() ?: throw IOException("缺少评论编号")
        if (endpoint.endsWith("/context")) {
            val target = rows.singleOrNull { it.id == parent } ?: throw IOException("未知评论")
            return JSONObject().put("page", JSONObject().put("key", path))
                .put("ancestors", JSONArray(target.ancestors().map { it.json() }))
                .put("focus", target.json()).toString()
        }
        if (!endpoint.endsWith("/replies") || url.queryParameter("limit") != "10" ||
            url.queryParameter("depth") != "1" || sort != "hot") throw IOException("回复分页参数不匹配")
        val offset = when (cursor) {
            null -> 0
            "next-$parent" -> 10
            else -> throw IOException("回复游标不匹配")
        }
        val page = "replies:$parent:$offset"
        requests.add(page)
        // 只让主楼第二页首次失败。若界面改为重拉首页、跳过游标或连续自动重试，请求轨迹都会不同。
        if (failSecondPage && parent == 100 && offset == 10 && requests.count { it == page } == 1)
            throw IOException("主楼第二页暂时不可用")
        val pending = rows.filter { it.parent == parent }.drop(offset)
        return JSONObject().apply {
            put("items", JSONArray(pending.take(10).map { it.json() }))
            if (pending.size > 10) put("next_cursor", "next-$parent")
        }.toString()
    }
}

/** UI 用例只读取请求轨迹，所有评论样本与界面一同结束，避免向其他验收场景提供额外接口。 */
fun SmokeApp.withCommentFixture(block: (List<String>) -> Unit, failSecondPage: Boolean = false, writable: Boolean = false) {
    check(packageName == "dev.asmrmoon.uitest" && commentFixture == null)
    val sample = CommentFixture(writable, failSecondPage)
    commentFixture = sample
    try {
        if (writable) runBlocking { account.login("fixture", "fixture", "") }
        block(sample.requests)
    } finally {
        commentFixture = null
        if (writable) runBlocking { account.logout() }
    }
}

/** 经生产环境 Retrofit、仓库与分页模型验证楼内数据，不挂载界面、不访问真实账号。 */
fun SmokeApp.verifyCommentData(report: (String) -> Unit) = runBlocking(Dispatchers.IO) {
    check(packageName == "dev.asmrmoon.uitest" && commentFixture == null)
    val sample = CommentFixture()
    commentFixture = sample
    try {
        report("1、解析只读评论、预览及直接和间接回复数量")
        val repository = CommentRepository(account.api, http)
        val discussion = repository.discussion(sample.path)
        check(!discussion.enabled && discussion.valid())
        val newest = CommentOrder.NEWEST
        val roots = discussion.list(null, null, newest).items.orEmpty()
        check(roots.map { it.id } == listOf(100L, 400L, 500L))
        val root = roots.first()
        check(root.reply_count == 12 && root.descendant_count == 14 && root.more_children == 10)
        val preview = ReplyPage.preview(root)
        check(preview.rows.map { it.id } == listOf(101L, 102L) && preview.next == null && preview.hasMore)
        check(!ReplyPage.preview(roots[1]).hasMore && ReplyPage.preview(roots[2]).rows.isEmpty())

        report("2、合并与预览重复的完整首页，按父项游标补齐第二页")
        val first = preview.merge(root.id, discussion.list(root.id, preview.next, newest))
        check(first.rows.map { it.id } == (101L..110L).toList() && first.hasMore && first.next == "next-100")
        check(first.rows[3].html.orEmpty().contains("sample.png"))
        val all = first.merge(root.id, discussion.list(root.id, first.next, newest))
        check(all.rows.map { it.id } == (101L..112L).toList() && !all.hasMore && all.next == null)

        report("3、验证深层回复的实际父项、被回复人和完整祖先链")
        val nested = checkNotNull(discussion.list(101L, null, newest).items?.single())
        check(nested.id == 201L && nested.root_id == 100L && nested.parent_id == 101L && nested.depth == 2)
        check(nested.reply_to?.id == 101L && nested.reply_to.name == "听众101")
        val context = discussion.context(301L)
        check(context.focus?.id == 301L && context.ancestors?.map { it.id } == listOf(100L, 101L, 201L))

        report("4、顶层按排序分开缓存，回复按父项和游标复用，强刷仅重取目标页")
        val again = repository.discussion(sample.path)
        val top = CommentOrder.TOP
        check(again.list(null, null, top).items?.first()?.id == 500L)
        check(again.list(null, null, newest).items?.first()?.id == 100L)
        check(again.list(root.id, null, top).items?.size == 10)
        check(again.list(root.id, first.next, top).items?.size == 2)
        check(sample.requests == listOf("page", "roots:newest", "replies:100:0", "replies:100:10", "replies:101:0", "roots:top"))
        again.list(root.id, null, top, force = true)
        again.list(root.id, first.next, newest)
        check(sample.requests.drop(6) == listOf("replies:100:0"))
    } finally {
        commentFixture = null
    }
}
