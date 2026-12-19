package dev.asmrmoon.data.repository

import com.google.gson.JsonObject
import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.MemoryCache
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.ChatApi
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.PageRights
import dev.asmrmoon.data.remote.dto.PostComment
import dev.asmrmoon.data.remote.dto.Report
import dev.asmrmoon.data.remote.dto.Ticket
import dev.asmrmoon.data.remote.dto.Vote
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.CommentOrder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

enum class Feed(val title: String) {
    MINE("我的评论"), RECENT("最近评论"), NOTICES("消息通知"), BLOCKS("屏蔽列表"), PROFILE("社区资料"), EMAIL("邮件提醒")
}

/** 社区资料中只有明确的布尔值 true 才能开放管理员分区。 */
internal fun communityFeeds(profile: JsonObject?): List<Feed> {
    val user = profile?.get("user")?.takeIf { it.isJsonObject }?.asJsonObject
    val flag = user?.get("is_admin")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
    return if (flag?.isBoolean == true && flag.asBoolean) Feed.entries else Feed.entries - Feed.RECENT
}

class CommentRepository(private val site: AsmrMoonApi, http: OkHttpClient,
    base: String = "https://moonchat.asmrmoon.com/api/v1/") {
    // Never use the authenticated site interceptor for the community host.
    private val chat = NetworkClient.community(http, base)

    private val lock = Mutex()
    private var cached: Pair<String?, Ticket>? = null
    private val threads = MemoryCache<String, Discussion>(12)
    suspend fun clear() = lock.withLock { cached = null; threads.clear() }

    private suspend fun bearer(path: String?): String = lock.withLock {
        val saved = cached?.takeIf { it.first == path && it.second.expires_at > System.currentTimeMillis() / 1000 + 60 }
        val ticket = saved?.second ?: (if (path == null) site.userTicket() else site.pageTicket(FileRequest(path))).checked()
        val value = ticket.ticket?.takeIf { it.isNotBlank() } ?: throw SiteError(401)
        cached = path to ticket
        "Bearer $value"
    }

    suspend fun discussion(path: String, force: Boolean = false): Discussion {
        if (!force) threads.get(path)?.takeIf { it.fresh(2 * MINUTE) && it.value.valid() }?.let { return it.value }
        val auth = bearer(path)
        val rights = chat.page(auth).checked()
        val settings = site.settings().checked()
        val expiry = lock.withLock { cached?.takeIf { it.first == path }?.second?.expires_at ?: 0L }
        return Discussion(chat, auth, rights, settings.commentsEnabled(), path, expiry) { threads.clear() }
            .also { threads.put(path, Timed(it)) }
    }

    suspend fun feed(kind: Feed, cursor: String?, query: String = ""): JsonObject {
        if (kind == Feed.EMAIL) return site.emailPrefs().checked()
        val auth = bearer(null)
        return when (kind) {
            Feed.MINE -> chat.mine(auth, cursor, query.trim().ifEmpty { null })
            Feed.RECENT -> chat.recent(auth, cursor)
            Feed.NOTICES -> chat.notifications(auth, cursor)
            Feed.BLOCKS -> chat.blocks(auth)
            Feed.PROFILE -> chat.me(auth)
            Feed.EMAIL -> error("Site preference")
        }.checked()
    }

    /** 站内通知使用个人票据，邮件偏好使用站点令牌。只提交变化的类别。 */
    internal suspend fun preference(email: Boolean, key: String, enabled: Boolean): Map<String, Boolean> {
        require(key in notificationKinds)
        val field = if (email) "categories" else "notify"
        val body = JsonObject().apply { add(field, JsonObject().apply { addProperty(key, enabled) }) }
        val result = if (email) site.saveEmail(body) else chat.saveSettings(bearer(null), body)
        if (result.code != 200) throw SiteError(result.code)
        val state = result.data?.child(field)?.preferences().orEmpty()
        return if (key in state) state else state + (key to enabled)
    }

    /** 个人列表支持解除已屏蔽用户，页面屏蔽使用独立的页面票据。 */
    internal suspend fun unblock(uuid: String) {
        require(validUser(uuid))
        val response = chat.unblock(bearer(null), uuid)
        if (response.code != 200) throw SiteError(response.code)
        threads.clear()
    }

    internal suspend fun commentsEnabled() = site.settings().checked().commentsEnabled()

    /** 删除前重验站点开关，成功后使关联讨论缓存失效。 */
    internal suspend fun deleteMine(id: Long) {
        require(id > 0)
        if (!commentsEnabled()) throw SiteError(403)
        val result = chat.deleteMine(bearer(null), id)
        if (result.code != 200) throw SiteError(result.code)
        threads.clear()
    }

    /** 未知数量与零条消息分开处理，失败时不清空已有通知。 */
    suspend fun unread(): Int? = chat.unread(bearer(null)).checked().unreadCount()

    suspend fun inbox(cursor: String?, unreadOnly: Boolean): InboxPage {
        val data = chat.notifications(bearer(null), cursor, if (unreadOnly) 1 else null).checked()
        return InboxPage(data.rows("items").mapNotNull { it.toNotice() }, data.text("next_cursor")?.takeUnless { it == cursor })
    }

    /** 单条和全部已读走同一接口，只有明确选择全部时才发送 all。 */
    suspend fun markRead(target: ReadTarget): Int? {
        val request = JsonObject().apply {
            when (target) {
                ReadTarget.All -> addProperty("all", true)
                is ReadTarget.One -> add("ids", com.google.gson.JsonArray().apply { add(target.id) })
            }
        }
        val result = chat.markRead(bearer(null), request)
        if (result.code !in 200..299) throw SiteError(result.code)
        return result.data?.child("unread")?.unreadCount()
    }
}

class Discussion(private val api: ChatApi, private val auth: String, val rights: PageRights, val enabled: Boolean,
    private val path: String, private val expires: Long = Long.MAX_VALUE, private val invalidate: () -> Unit = {}) {
    private val pages = MemoryCache<Triple<Long?, String?, CommentOrder?>, CommentPage>(12)
    fun valid() = expires > System.currentTimeMillis() / 1000 + 60
    /** 顶层按排序分别缓存。回复接口不接收顶层排序，沿用相同父评论的分页结果。 */
    suspend fun list(parent: Long?, cursor: String?, order: CommentOrder): CommentPage {
        val key = Triple(parent, cursor, order.takeIf { parent == null })
        pages.get(key)?.takeIf { it.fresh(2 * MINUTE) && valid() }?.let { return it.value }
        val result = if (parent != null) api.replies(auth, parent, cursor).checked()
        else api.comments(auth, order.wire, cursor).checked()
        pages.put(key, Timed(result))
        return result
    }
    /** 外部链接只提供编号。只展示服务端明确返回的同一条评论，缺失时不拿父评论替代。 */
    suspend fun context(id: Long): dev.asmrmoon.data.remote.dto.ThreadContext {
        require(id > 0)
        val result = api.context(auth, id).checked()
        val page = result.page?.key
        if (result.focus?.id != id || page != null && page.trimEnd('/') != path.trimEnd('/')) throw SiteError(404)
        return result
    }
    suspend fun card(uuid: String): JsonObject {
        require(validUser(uuid))
        return api.card(auth, uuid).checked()
    }
    /** 资料卡使用页面票据，个人屏蔽列表的解除操作使用个人票据。 */
    internal suspend fun setBlocked(uuid: String, blocked: Boolean) {
        require(validUser(uuid))
        val result = if (blocked) api.block(auth, uuid) else api.unblock(auth, uuid)
        if (result.code != 200) throw SiteError(result.code)
        pages.clear()
        invalidate()
    }
    internal suspend fun mentions(query: String): List<Mention> {
        if (!rights.writable(enabled)) throw SiteError(403)
        return api.mentions(auth, query).checked().rows("items").mapNotNull { row ->
            val name = row.text("name") ?: return@mapNotNull null
            val uuid = row.text("uuid")?.takeIf(::validUser) ?: return@mapNotNull null
            Mention(name, uuid)
        }.take(8)
    }
    internal val allowImages get() = rights.writable(enabled) && rights.settings?.allow_images == true
    internal val maxLength get() = rights.settings?.max_length?.takeIf { it > 0 } ?: 5000

    /** 用户确认发表后才上传附件，服务端返回的地址仅允许来自站点图片域。 */
    internal suspend fun upload(image: ByteArray): String {
        if (!allowImages) throw SiteError(403)
        require(image.size in 1..(5 * 1024 * 1024))
        val result = api.image(auth, image.asJpeg()).checked()
        return chatImage(result.text("url")) ?: throw SiteError(502)
    }
    suspend fun emoji() = api.emoji().checked()
    suspend fun change(action: String, item: Comment?, text: String) {
        if (!rights.writable(enabled)) throw SiteError(403)
        val response = when (action) {
            "发表", "回复" -> {
                if (text.isBlank() || text.codePointCount(0, text.length) > maxLength) throw SiteError(400)
                api.publish(auth, PostComment(text.trim(), item?.id))
            }
            "举报" -> api.report(auth, requireNotNull(item).id, Report(text.trim()))
            "删除" -> {
                if (item?.can?.delete != true) throw SiteError(403)
                api.delete(auth, item.id)
            }
            "赞", "踩" -> {
                val v = if (action == "赞") 1 else -1
                val row = requireNotNull(item)
                api.vote(auth, row.id, Vote(if (row.my_vote == v) 0 else v))
            }
            else -> error("Unknown action")
        }
        if (response.code !in 200..299) throw SiteError(response.code)
        pages.clear()
        invalidate()
    }
}

fun JsonObject.text(vararg fields: String): String? = fields.firstNotNullOfOrNull { key ->
    get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
}
fun JsonObject.rows(vararg fields: String): List<JsonObject> = fields.firstNotNullOfOrNull { key ->
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
}.orEmpty()
