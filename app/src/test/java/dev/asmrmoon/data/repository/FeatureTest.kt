package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.CommentOrder
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Permissions
import dev.asmrmoon.playback.ListeningTracker
import dev.asmrmoon.playback.PlaybackClock
import dev.asmrmoon.util.clock
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FeatureTest {
    private val site = MockWebServer()
    private val community = MockWebServer()
    private val http = OkHttpClient()
    private val api = NetworkClient.site(http, site.url("/").toString())
    private val chat = CommentRepository(api, http, community.url("/api/v1/").toString())
    private fun MockWebServer.ok(data: String) = enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
    private fun MockWebServer.request() = requireNotNull(takeRequest(3, TimeUnit.SECONDS))
    @After fun stop() { site.shutdown(); community.shutdown() }

    @Test fun preferenceWritesOnlyOneKeyAndUsesSeparateHosts() = runBlocking {
        site.ok("""{"categories":{"reply":false,"system":true,"claim":true}}""")
        assertEquals(mapOf("reply" to false, "system" to true), chat.preference(true, "reply", false))
        val mail = site.request()
        assertEquals("/api/me/moonchat/email_prefs", mail.path)
        assertEquals("""{"categories":{"reply":false}}""", mail.body.readUtf8())
        site.ok("""{"ticket":"personal","expires_at":4102444800}""")
        community.ok("""{"notify":{"mention":true}}""")
        assertEquals(true, chat.preference(false, "mention", true)["mention"])
        assertEquals("/api/moonchat/user_ticket", site.request().path)
        val notice = community.request()
        assertEquals("PUT", notice.method)
        assertEquals("/api/v1/me/settings", notice.path)
        assertEquals("""{"notify":{"mention":true}}""", notice.body.readUtf8())
        community.ok("""{"items":[]}""")
        chat.feed(Feed.MINE, null, " rain ")
        assertTrue(community.request().path.orEmpty().contains("q=rain"))
        community.ok("null")
        chat.unblock("member")
        assertEquals("/api/v1/blocks/member", community.request().path)
    }

    @Test fun deleteMyCommentHonorsSiteSwitch() {
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"false"}""")
        assertThrows(SiteError::class.java) { runBlocking { chat.deleteMine(4) } }
        assertEquals(0, community.requestCount)
    }

    @Test fun measuresElapsedPlaybackWithoutPausesSeeksOrDoubleSpeedInflation() {
        val clock = PlaybackClock()
        clock.update(0, 120000, true)
        clock.update(1000, 122000, false)
        clock.update(10000, 260000, true)
        clock.update(11000, 260500, false)
        assertEquals(1.5, clock.drain(), 0.001)
        assertEquals(0.0, clock.drain(), 0.001)
    }

    @Test fun startHeartbeatPauseReplayAndEndInOrder() {
        site.ok("""{"session_id":"abc"}""")
        repeat(5) { site.ok("null") }
        val t = ListeningTracker(api) { "listener" }
        fun tick(time: Long, pos: Long, playing: Boolean) = t.tick(time, "/a.mp3", pos, 60000, playing, "mock")
        tick(0, 0, false)
        tick(1000, 5000, true)
        tick(31000, 35000, true)
        tick(32000, 36000, false)
        tick(84000, 36000, true)
        tick(85000, 37000, true)
        t.replay()
        tick(86000, 0, true)
        tick(86500, 500, true)
        t.close()
        val events = List(6) { site.request() }
        assertEquals(listOf("start","heartbeat","heartbeat","heartbeat","replay","end"), events.map { it.path!!.substringAfterLast('/') })
        val bodies = events.map { JsonParser.parseString(it.body.readUtf8()).asJsonObject }
        assertEquals("audio", bodies.first()["file_type"].asString)
        assertEquals(32.5, bodies.sumOf { it["played_delta"]?.asDouble ?: 0.0 }, 0.001)
        assertEquals(0.5, bodies.last()["final_time"].asDouble, 0.001)
    }

    @Test fun guestOrMissingSignatureNeverStartsSession() {
        val t = ListeningTracker(api) { null }
        t.tick(0, "/test.mp3", 0, 10000, true, "mock")
        t.close()
        val signed = ListeningTracker(api) { "test" }
        signed.tick(0, "/test.mp3", 0, 10000, true, null)
        signed.close()
        assertEquals(0, site.requestCount)
    }

    @Test fun authorLookupUsesCategoryAndAuthor() {
        assertEquals("/分类/作者", authorOf(MediaEntry("/分类/作者/专辑/作品.mp3", MediaType.AUDIO))?.path)
        assertNull(authorOf(MediaEntry("/分类/作品.mp3", MediaType.AUDIO)))
    }

    @Test fun labelsAndMetadata() = runBlocking {
        site.ok("""{"content":[{"id":2,"name":"自然"}]}""")
        site.ok("""[{"path":"/rain.mp3","type":3}]""")
        site.ok("""{"header":"介绍","readme":"说明","size":4096}""")
        val id = api.labels().checked().content!!.single().id
        val path = api.tagged(id).checked().single().path!!
        assertEquals("说明", api.get(FileRequest(path)).checked().readme)
        site.request()
        assertEquals("/api/label_file_binding/get_file_by_label?label_id=2", site.request().path)
    }

    @Test fun reorderUsesServerNeighborsAndAuthorFiltering() = runBlocking {
        val library = SiteFavoriteRepository(api)
        site.ok("""{"content":[],"has_more":false}""")
        library.page(0, "A B")
        assertEquals("A B", site.request().requestUrl!!.queryParameter("author"))
        site.ok("null")
        val rows = listOf("/a", "/b", "/c").map { MediaEntry(it, MediaType.FOLDER) }
        assertEquals("/a", library.move(rows, 0, 1)[1].path)
        val body = JsonParser.parseString(site.request().body.readUtf8()).asJsonObject
        assertEquals("/b", body["prev_path"].asString)
        assertEquals("/c", body["next_path"].asString)
    }

    private fun prepare(enabled: Boolean, can: Boolean = true) {
        site.ok("""{"ticket":"page"}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"$enabled"}""")
        community.ok("""{"can_comment":$can,"closed":false}""")
    }

    @Test fun disabledCommentsStillReadButCannotWrite() {
        prepare(false)
        community.ok("""{"items":[{"id":2,"html":"ok"}],"next_cursor":"abc"}""")
        val d = runBlocking { chat.discussion("/test") }
        assertEquals("abc", runBlocking { d.list(null, null, CommentOrder.NEWEST) }.next_cursor)
        assertThrows(SiteError::class.java) { runBlocking { d.change("发表", null, "example") } }
        assertThrows(SiteError::class.java) { runBlocking { d.upload(byteArrayOf(1)) } }
        assertThrows(SiteError::class.java) { runBlocking { d.mentions("sample") } }
        assertEquals(2, community.requestCount)
        assertEquals("Bearer page", community.request().getHeader("Authorization"))
        assertEquals("/api/moonchat/ticket", site.request().path)
        assertNull(site.request().getHeader("Authorization"))
    }

    @Test fun onlySelectedNamesAndKnownImageFacesAreEncoded() {
        val users = listOf(Mention("小雨", "member"))
        val faces = listOf(Face("星", ":[星]", "https://img.moonchat.asmrmoon.com/star"))
        val content = encodeComment("@小雨，@小雨天 @别人 :[星] :[未知]", users, faces)
        assertEquals("""<@member>，@小雨天 @别人 <img src="https://img.moonchat.asmrmoon.com/star" atk-emoticon="星"> :[未知]""", content)
        assertNull(chatImage("https://asmrmoon.com.invalid/x"))
        assertNull(chatImage("http://asmrmoon.com/x"))
    }

    @Test fun pageTicketForUploadAndBlock() = runBlocking {
        site.ok("""{"ticket":"page"}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        community.ok("""{"can_comment":true,"settings":{"allow_images":true,"max_length":1000}}""")
        val session = chat.discussion("/test")
        community.request()
        assertEquals(1000, session.maxLength)
        community.ok("""{"url":"https://img.moonchat.asmrmoon.com/file.jpg"}""")
        session.upload(byteArrayOf(1))
        val img = community.request()
        assertEquals("/api/v1/images", img.path)
        assertEquals("Bearer page", img.getHeader("Authorization"))
        assertTrue(img.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
        community.ok("null")
        session.setBlocked("person", true)
        assertEquals("PUT", community.request().method)
        community.ok("""{"items":[{"uuid":"person","name":"小雨"}]}""")
        assertEquals("person", session.mentions("雨").single().uuid)
        assertEquals("雨", community.request().requestUrl?.queryParameter("q"))
    }

    @Test fun pagePermissionOverridesEnabledSite() {
        prepare(true, false)
        val d = runBlocking { chat.discussion("/test") }
        assertThrows(SiteError::class.java) { runBlocking { d.change("发表", null, "example") } }
        assertEquals(1, community.requestCount)
    }

    @Test fun topLevelAndReplySortUseDifferentNames() = runBlocking {
        prepare(false)
        repeat(3) { community.ok("""{"items":[]}""") }
        val room = chat.discussion("/test")
        room.list(null, null, CommentOrder.TOP)
        room.list(null, null, CommentOrder.RELEVANT)
        room.list(12, null, CommentOrder.RELEVANT)
        community.request()
        assertEquals("top", community.request().requestUrl!!.queryParameter("sort"))
        assertEquals("relevant", community.request().requestUrl!!.queryParameter("sort"))
        assertEquals("hot", community.request().requestUrl!!.queryParameter("sort"))
    }

    @Test fun discussionCacheRespectsTopOrderAndCursorButSharesReplies() = runBlocking {
        site.ok("""{"ticket":"page","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"false"}""")
        community.ok("""{"can_comment":false}""")
        val room = chat.discussion("/test")
        (1..4).forEach { community.ok("""{"items":[{"id":$it}]}""") }
        suspend fun fetch(parent: Long?, cursor: String?, order: CommentOrder) =
            room.list(parent, cursor, order).items!!.single().id
        assertEquals(1L, fetch(null, null, CommentOrder.NEWEST))
        assertEquals(2L, fetch(null, null, CommentOrder.RELEVANT))
        assertEquals(3L, fetch(null, "next", CommentOrder.RELEVANT))
        assertEquals(1L, fetch(null, null, CommentOrder.NEWEST))
        assertEquals(4L, fetch(1L, null, CommentOrder.TOP))
        assertEquals(4L, fetch(1L, null, CommentOrder.RELEVANT))
        assertEquals(5, community.requestCount)
    }

    /** 页面权限返回前，通知轮询会先换用个人票据，原页面的有效期不能随之消失。 */
    @Test fun personalPollingDoesNotChangePageExpiry() = runBlocking {
        site.ok("""{"ticket":"page","expires_at":4102444800}""")
        site.ok("""{"ticket":"personal","expires_at":4102444800}""")
        val opening = async { chat.discussion("/test") }
        val page = withContext(Dispatchers.IO) { community.request() }
        assertEquals("Bearer page", page.getHeader("Authorization"))
        val polling = async { chat.unread() }
        val personal = withContext(Dispatchers.IO) { community.request() }
        assertEquals("Bearer personal", personal.getHeader("Authorization"))
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        repeat(2) { community.ok("""{"can_comment":false,"count":0}""") }
        assertEquals(0, polling.await())
        val room = opening.await()
        assertTrue(room.valid())
        assertSame(room, chat.discussion("/test"))
    }

    /** 即使过期时间尚远，被拒绝的票据也不能用于用户发起的重试。 */
    @Test fun forceRenewalBypassesRejectedTicket() = runBlocking {
        site.ok("""{"ticket":"old","expires_at":4102444800}""")
        community.enqueue(MockResponse().setBody("""{"code":401}"""))
        assertEquals(401, (runCatching { chat.discussion("/test") }.exceptionOrNull() as SiteError).status)
        site.ok("""{"ticket":"new","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"false"}""")
        community.ok("""{"can_comment":false}""")
        assertTrue(chat.discussion("/test", force = true).valid())
        assertEquals("Bearer old", community.request().getHeader("Authorization"))
        assertEquals("Bearer new", community.request().getHeader("Authorization"))
    }

    /** 模拟账号清理发生在权限请求途中，后续打开不能取到清理前发出的旧会话。 */
    @Test fun clearDuringPageFetchPreventsOldSessionReuse() = runBlocking {
        site.ok("""{"ticket":"old","expires_at":4102444800}""")
        val opening = async { chat.discussion("/test") }
        withContext(Dispatchers.IO) { community.request() }
        chat.clear()
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"false"}""")
        community.ok("""{"can_comment":false}""")
        val old = opening.await()
        site.ok("""{"ticket":"new","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        community.ok("""{"can_comment":true}""")
        val renewed = chat.discussion("/test")
        assertNotSame(old, renewed)
        assertTrue(renewed.enabled)
        assertEquals("Bearer new", community.request().getHeader("Authorization"))
    }

    @Test fun commentLinksRequireExactTargetAndPage() {
        prepare(false)
        val room = runBlocking { chat.discussion("/test") }
        community.ok("""{"focus":{"id":17},"page":{"key":"/test/"}}""")
        assertEquals(17L, runBlocking { room.context(17).focus!!.id })
        for (reply in listOf("""{"focus":{"id":17},"page":{"key":"/else"}}""", """{"focus":{"id":18}}""", "{}")) {
            community.ok(reply)
            assertEquals(404, assertThrows(SiteError::class.java) { runBlocking { room.context(17) } }.status)
        }
    }

    @Test fun mockCommentOperationsUseCorrectRoutes() = runBlocking {
        prepare(true)
        repeat(5) { community.ok("null") }
        val d = chat.discussion("/test")
        val c = Comment(22, null, null, 0, null, Permissions(true), 0, 0, 0)
        d.change("发表", null, "hello")
        d.change("回复", c, "reply")
        d.change("赞", c, "")
        d.change("举报", c, "test")
        d.change("删除", c, "")
        community.request()
        val requests = List(5) { community.request() }
        assertEquals(listOf("POST","POST","PUT","POST","DELETE"), requests.map { it.method })
        assertEquals(22L, JsonParser.parseString(requests[1].body.readUtf8()).asJsonObject["parent_id"].asLong)
        assertEquals("/api/v1/comments/22/vote", requests[2].path)
    }

    @Test fun publishAcceptsDirectAndWrappedCommentsIncludingImageOnlyReplies() = runBlocking {
        prepare(true)
        val room = chat.discussion("/test")
        community.ok("""{"id":5,"html":"<p>晚安</p>"}""")
        val root = requireNotNull(room.change("发表", null, "晚安"))
        assertEquals(5L, root.id)
        community.ok("""{"comment":{"id":7,"parent_id":5,"html":"<p><img src='https://asmrmoon.com/sample.jpg'></p>"}}""")
        val reply = requireNotNull(room.change("回复", root, "图片"))
        assertEquals(7L, reply.id)
        assertEquals(root.id, reply.parent_id)
        assertEquals(3, community.requestCount)
    }

    /** 已确认的发布不因回显缺失、类型异常或楼层错误而重发。 */
    @Test fun publishWithoutVerifiedRowReturnsNullAndNeverResends() = runBlocking {
        prepare(true)
        val room = chat.discussion("/test")
        val root = Comment(5, null, null, 0, null, null, 0, 0, 0)
        val payloads = listOf(
            "null", "true", "7", "[]", "{}", """{"id":6,"html":"缺失父楼"}""",
            """{"comment":{"id":6,"parent_id":9,"html":"其他楼"}}""",
            """{"id":0,"parent_id":5,"html":"编号无效"}""",
            """{"id":5,"parent_id":5,"html":"自引用"}""",
            """{"id":6,"parent_id":5,"html":"<p>&nbsp;<br></p>"}""",
            """{"id":6,"parent_id":5,"html":"<img src='https://invalid.example/sample.jpg'>"}""",
            """{"id":6,"parent_id":5,"html":"有文字","author":[]}""",
        )
        for (payload in payloads) {
            community.ok(payload)
            assertNull(payload, room.change("回复", root, "回复"))
        }
        assertEquals(1 + payloads.size, community.requestCount)
    }

    /** 举报和失败不改变页面内容，投票仅更新主列表和所在父楼，并使当前作品下次打开时重建会话。 */
    @Test fun voteEvictsOnlyRelevantPagesAndReportDoesNotEvict() = runBlocking {
        repeat(2) {
            site.ok("""{"ticket":"page","expires_at":4102444800}""")
            site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
            community.ok("""{"can_comment":true}""")
        }
        val other = chat.discussion("/other")
        val room = chat.discussion("/test")
        val target = Comment(3, null, null, 0, null, null, 0, 0, 0, parent_id = 2)
        suspend fun read(parent: Long?) = room.list(parent, null, CommentOrder.TOP)
        repeat(4) { community.ok("""{"items":[]}""") }
        val roots = read(null)
        val parent = read(2)
        val own = read(3)
        val unrelated = read(4)
        community.ok("null")
        assertNull(room.change("举报", target, "示例"))
        community.enqueue(MockResponse().setBody("""{"code":401}"""))
        val failure = runCatching { room.change("赞", target, "") }.exceptionOrNull()
        assertEquals(401, (failure as SiteError).status)
        assertEquals(8, community.requestCount)
        assertSame(room, chat.discussion("/test"))
        assertSame(roots, read(null))
        assertSame(parent, read(2))
        community.ok("null")
        assertNull(room.change("赞", target, ""))
        repeat(2) { community.ok("""{"items":[]}""") }
        assertSame(unrelated, read(4))
        assertSame(own, read(3))
        assertNotSame(roots, read(null))
        assertNotSame(parent, read(2))
        assertSame(other, chat.discussion("/other"))
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        community.ok("""{"can_comment":true}""")
        assertNotSame(room, chat.discussion("/test"))
        assertEquals(12, community.requestCount)
    }

    @Test fun publishingAndDeletingAffectTargetAndParentButNotSibling() = runBlocking {
        site.ok("""{"ticket":"page","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        community.ok("""{"can_comment":true}""")
        val room = chat.discussion("/test")
        val target = Comment(3, null, null, 0, null, Permissions(true), 0, 0, 0, parent_id = 2, root_id = 1)
        suspend fun read(parent: Long) = room.list(parent, null, CommentOrder.NEWEST)
        repeat(4) { community.ok("""{"items":[]}""") }
        val sibling = read(4)
        var previous = (1L..3L).map { read(it) }
        for (action in listOf("回复", "删除")) {
            community.ok("null")
            assertNull(room.change(action, target, "示例"))
            repeat(3) { community.ok("""{"items":[]}""") }
            assertSame(sibling, read(4))
            val updated = (1L..3L).map { read(it) }
            updated.indices.forEach { assertNotSame(previous[it], updated[it]) }
            previous = updated
        }
    }

    @Test fun recentCommentsRequireExplicitCommunityAdmin() {
        val ordinary = Feed.entries - Feed.RECENT
        assertEquals(ordinary, communityFeeds(null))
        for (json in listOf("{}", """{"user":null}""", """{"user":{"is_admin":false}}""",
            """{"user":{"is_admin":"true"}}""", """{"user":{"is_admin":1}}""",
            """{"user":{"is_admin":null}}""", """{"is_admin":true}""")) {
            assertEquals(json, ordinary, communityFeeds(JsonParser.parseString(json).asJsonObject))
        }
    }

    @Test fun communityProfileControlsRecentAccessAcrossAccounts() = runBlocking {
        repeat(2) { site.ok("""{"ticket":"user","expires_at":4102444800}""") }
        community.ok("""{"user":{"is_admin":true}}""")
        community.ok("""{"user":{"is_admin":false}}""")
        assertEquals(Feed.entries, communityFeeds(chat.feed(Feed.PROFILE, null)))
        assertEquals("/api/v1/me", community.request().path)
        chat.clear()
        assertEquals(Feed.entries - Feed.RECENT, communityFeeds(chat.feed(Feed.PROFILE, null)))
    }

    @Test fun validTicketIsReusedUntilAccountChange() = runBlocking {
        repeat(2) { site.ok("""{"ticket":"user","expires_at":4102444800}""") }
        repeat(3) { community.ok("""{"items":[]}""") }
        chat.feed(Feed.MINE, null)
        chat.feed(Feed.RECENT, null)
        assertEquals(1, site.requestCount)
        chat.clear()
        chat.feed(Feed.NOTICES, null)
        assertEquals(2, site.requestCount)
    }

    @Test fun communityUsesIndependentUserTicket() = runBlocking {
        site.ok("""{"ticket":"user"}""")
        community.ok("""{"items":[]}""")
        chat.feed(Feed.MINE, null)
        assertEquals("/api/moonchat/user_ticket", site.request().path)
        assertEquals("Bearer user", community.request().getHeader("Authorization"))
    }

    @Test fun inboxUsesNotificationCountAndUnreadFilter() = runBlocking {
        site.ok("""{"ticket":"user","expires_at":4102444800}""")
        community.ok("""{"notifications":3,"count":12}""")
        community.ok("""{"items":[{"id":42,"kind":"reply","actor":{"name":"A"},"read":false,
            "page":{"title":"雨声","key":"/rain.mp3"},"comment":{"id":9,"excerpt":"晚安"}}],"next_cursor":"abc"}""")
        community.ok("""{"items":[],"next_cursor":"abc"}""")
        assertEquals(3, chat.unread())
        val page = chat.inbox(null, true)
        assertEquals("/rain.mp3", page.items.single().path)
        assertEquals(9L, page.items.single().commentId)
        assertEquals("晚安", page.items.single().excerpt)
        assertNull(chat.inbox(page.cursor, false).cursor)
        assertEquals("/api/v1/notifications/unread_count", community.request().path)
        assertEquals("/api/v1/notifications?limit=20&unread=1", community.request().path)
        assertEquals("/api/v1/notifications?limit=20&cursor=abc", community.request().path)
    }

    @Test fun readOperationsKeepIdsAndAllDistinct() = runBlocking {
        site.ok("""{"ticket":"user","expires_at":4102444800}""")
        community.ok("""{"unread":{"notifications":1}}""")
        community.ok("""{"unread":{"notifications":0}}""")
        assertEquals(1, chat.markRead(ReadTarget.One(com.google.gson.JsonPrimitive(42))))
        assertEquals(0, chat.markRead(ReadTarget.All))
        val first = community.request()
        assertEquals("POST", first.method)
        assertEquals("/api/v1/notifications/read", first.path)
        assertEquals("""{"ids":[42]}""", first.body.readUtf8())
        assertEquals("""{"all":true}""", community.request().body.readUtf8())
    }

    @Test fun noticeCannotOpenRemoteOrTraversalPaths() {
        for (path in listOf("https://example.org", "//example.org", "/a/../b")) {
            val row = JsonParser.parseString("""{"id":"x","page":{"key":"$path"}}""").asJsonObject
            assertNull(requireNotNull(row.toNotice()).path)
        }
        assertNull(JsonParser.parseString("{}").asJsonObject.unreadCount())
    }
}
