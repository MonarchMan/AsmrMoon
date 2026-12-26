package dev.asmrmoon.ui.community

import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.model.CommentOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

/** 让页面协程在同一线程交错执行，凭服务端收到的请求控制响应时机。 */
class CommentStateTest {
    private val site = MockWebServer()
    private val community = MockWebServer()
    private val http = OkHttpClient()
    private val chat = CommentRepository(NetworkClient.site(http, site.url("/").toString()), http, community.url("/").toString())

    @After fun close() { site.shutdown(); community.shutdown() }

    private fun MockWebServer.ok(data: String) = enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))

    /** 只等待页面创建的请求完成，不依赖固定休眠时间。 */
    private suspend fun CoroutineScope.settle() {
        val pending = coroutineContext.job.children.toList()
        withTimeout(5_000) { pending.joinAll() }
    }

    private suspend fun request() = withContext(Dispatchers.IO) {
        requireNotNull(community.takeRequest(3, TimeUnit.SECONDS))
    }

    private suspend fun CoroutineScope.open(writable: Boolean = false): CommentState {
        site.ok("""{"ticket":"sample","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"$writable"}""")
        community.ok("""{"can_comment":$writable,"comment_count":5}""")
        community.ok("""{"items":[{"id":1,"reply_count":2,"children":[{"id":11,"parent_id":1}]},
            {"id":2,"reply_count":1}],"next_cursor":"roots"}""")
        val state = CommentState(chat, "/test", this)
        state.load()
        settle()
        request()
        assertEquals("newest", request().requestUrl!!.queryParameter("sort"))
        return state
    }

    @Test fun postingUnderReplyKeepsSiblingAndUpdatesOnlyTarget() = runBlocking {
        val state = open(writable = true)
        state.toggle(state.roots.first())
        val target = state.branches.getValue(1).page.rows.single()
        community.ok("""{"comment":{"id":31,"html":"<p>已收到</p>","parent_id":11,"can":{"delete":true}}}""")
        state.submit("回复", target, "已收到")
        assertEquals("POST", request().method)
        assertEquals(6, state.total)
        assertTrue(state.branches.getValue(11).expanded)
        val row = state.branches.getValue(11).page.rows.single()
        assertEquals(31L, row.id)
        assertEquals(1, state.branches.getValue(1).page.rows.single().reply_count)
        community.ok("null")
        state.submit("赞", row, "")
        assertEquals("PUT", request().method)
        val voted = state.branches.getValue(11).page.rows.single()
        assertEquals(1, voted.my_vote)
        assertEquals(1, voted.up)
        community.ok("null")
        state.submit("删除", voted, "")
        assertEquals("DELETE", request().method)
        assertNull(state.branches[11])
        assertEquals(5, state.total)
        assertEquals(0, state.branches.getValue(1).page.rows.single().reply_count)
        assertEquals("roots", state.next)
        assertEquals(5, community.requestCount)
    }

    @Test fun emptyPublishResultRetriesReadingButNeverPostsTwice() = runBlocking {
        val state = open(writable = true)
        community.ok("null")
        community.enqueue(MockResponse().setResponseCode(503))
        state.submit("回复", state.roots.first(), "这段很好")
        settle()
        assertEquals("POST", request().method)
        assertEquals("/comments/1/replies", request().requestUrl!!.encodedPath)
        assertTrue(state.syncFailed)
        community.ok("""{"items":[{"id":13,"parent_id":1},{"id":11,"parent_id":1}]}""")
        state.retrySync()
        settle()
        assertEquals("GET", request().method)
        assertFalse(state.syncFailed)
        assertEquals(listOf(13L, 11L), state.branches.getValue(1).page.rows.map { it.id })
        assertEquals(5, community.requestCount)
    }

    @Test fun twoBranchesLoadConcurrentlyAndMergeOnce() = runBlocking {
        val state = open()
        state.toggle(state.roots[0])
        assertEquals(11L, state.branches.getValue(1).page.rows.single().id)
        state.moreReplies(1)
        state.moreReplies(1)
        state.toggle(state.roots[1])
        val paths = setOf(request().requestUrl!!.encodedPath, request().requestUrl!!.encodedPath)
        assertEquals(setOf("/comments/1/replies", "/comments/2/replies"), paths)
        // 两个响应可按任意顺序返回，当前楼只接纳归属自己的回复。
        repeat(2) {
            community.ok("""{"items":[{"id":11,"parent_id":1,"up":3},{"id":12,"parent_id":1},{"id":21,"parent_id":2}]}""")
        }
        settle()
        val first = state.branches.getValue(1).page.rows
        assertEquals(listOf(11L, 12L), first.map { it.id })
        assertEquals(3, first.first().up)
        assertEquals(21L, state.branches.getValue(2).page.rows.single().id)
        assertEquals(4, community.requestCount)
    }

    @Test fun collapseWhileLoadingKeepsLateResultHiddenUntilReopened() = runBlocking {
        val state = open()
        val item = state.roots[1]
        state.toggle(item)
        request()
        state.toggle(item)
        community.ok("""{"items":[{"id":21,"parent_id":2}]}""")
        settle()
        assertFalse(state.branches.getValue(2).expanded)
        state.toggle(item)
        assertTrue(state.branches.getValue(2).expanded)
        assertEquals(21L, state.branches.getValue(2).page.rows.single().id)
        assertEquals(3, community.requestCount)
    }

    @Test fun orderChangeDiscardsOldBranchesAndTheirPendingResponses() = runBlocking {
        val state = open()
        state.toggle(state.roots[1])
        request()
        state.load(sort = CommentOrder.TOP)
        assertTrue(state.roots.isEmpty())
        assertTrue(state.branches.isEmpty())
        assertEquals("top", request().requestUrl!!.queryParameter("sort"))
        // 两条请求都在排序切换之后返回，同一编号在新排序里仍应处于未展开状态。
        repeat(2) { community.ok("""{"items":[{"id":2,"reply_count":1}]}""") }
        settle()
        assertEquals(CommentOrder.TOP, state.order)
        assertEquals(2L, state.roots.single().id)
        assertTrue(state.branches.isEmpty())
        assertNull(state.next)
    }

    @Test fun replyFailureKeepsRowsAndRetriesOnlyOriginalCursor() = runBlocking {
        val state = open()
        state.toggle(state.roots.first())
        community.ok("""{"items":[{"id":11,"parent_id":1}],"next_cursor":"p2"}""")
        state.moreReplies(1)
        settle()
        request()
        community.enqueue(MockResponse().setBody("""{"code":503}"""))
        state.moreReplies(1)
        settle()
        assertEquals("p2", request().requestUrl!!.queryParameter("cursor"))
        val failed = state.branches.getValue(1)
        assertNotNull(failed.error)
        assertFalse(failed.loading)
        assertEquals(11L, failed.page.rows.single().id)
        assertNull(state.error)
        community.ok("""{"items":[{"id":12,"parent_id":1}]}""")
        state.moreReplies(1)
        settle()
        assertEquals("p2", request().requestUrl!!.queryParameter("cursor"))
        val retried = state.branches.getValue(1)
        assertNull(retried.error)
        assertEquals(listOf(11L, 12L), retried.page.rows.map { it.id })
        assertFalse(retried.page.hasMore)
        assertEquals("roots", state.next)
    }
}
