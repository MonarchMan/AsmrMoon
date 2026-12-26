package dev.asmrmoon.ui.community

import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.domain.threadCount
import dev.asmrmoon.model.CommentOrder
import dev.asmrmoon.model.Permissions
import kotlinx.coroutines.async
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

    /** 定位跟随实际加载状态。等到已有页返回后才允许启动，旧任务不能清除新请求。 */
    @Test fun pendingLocationSurvivesPageLoadAndAnOlderCompletion() = runBlocking {
        val state = open()
        val locator = CommentLocator()
        locator.find(11)
        val first = checkNotNull(locator.pending(state))
        community.ok("""{"items":[]}""")
        state.load(more = true)
        assertNull(locator.pending(state))
        locator.finish(state, first)
        settle()
        assertSame(first, locator.pending(state))

        locator.find(11)
        val next = checkNotNull(locator.pending(state))
        assertNotSame(first, next)
        locator.finish(state, first)
        assertSame(next, locator.pending(state))
        locator.finish(state, next)
        assertNull(locator.pending(state))
    }

    /** 每一级只有一条直接回复，验证首批按展示条数补齐，在第五条停止。 */
    private suspend fun CoroutineScope.longThread(): CommentState {
        site.ok("""{"ticket":"sample","expires_at":4102444800}""")
        site.ok("""{"comment_provider":"moonchat","comment_enabled":"true"}""")
        community.ok("""{"can_comment":true}""")
        community.ok("""{"items":[{"id":1,"reply_count":1,"descendant_count":6,
            "children":[{"id":2,"parent_id":1,"reply_count":1}]}]}""")
        val state = CommentState(chat, "/test", this)
        state.load()
        settle()
        repeat(2) { request() }
        return state
    }

    private fun childOf(parent: Int) {
        community.ok("""{"items":[{"id":${parent+1},"parent_id":$parent,"root_id":1,
            "reply_count":${if (parent == 6) 0 else 1}}]}""")
    }

    /** 接口按直接回复取页，第一页与主楼预览重合。 */
    private fun directPage(range: IntRange, next: String? = null) {
        val items = range.joinToString(",") { """{"id":$it,"parent_id":1,"root_id":1}""" }
        community.ok("""{"items":[$items],"next_cursor":${next?.let { "\"$it\"" } ?: "null"}}""")
    }

    /** 只统计屏幕会展示的回复，主楼和楼尾不占名额。 */
    private fun CommentState.shown() = rows().filterIsInstance<ThreadRow.Post>().filter { it.reply }.map { it.item.id }

    @Test fun partialPreviewBatchesUseCacheBeforeFetchingAndNeverDoubleCountRetry() = runBlocking {
        val state = open()
        val root = state.roots.first()
        directPage(11..20, "next")
        state.toggle(root)
        settle()
        assertEquals((11L..15L).toList(), state.shown())
        assertNull(request().requestUrl!!.queryParameter("cursor"))
        community.enqueue(MockResponse().setResponseCode(503))
        repeat(2) { state.moreReplies(1) }
        assertEquals((11L..20L).toList(), state.shown())
        settle()
        assertEquals("next", request().requestUrl!!.queryParameter("cursor"))
        assertNotNull(state.branches.getValue(1).error)
        directPage(21..28)
        state.moreReplies(1)
        settle()
        assertEquals("next", request().requestUrl!!.queryParameter("cursor"))
        assertEquals((11L..25L).toList(), state.shown())
        val footer = state.rows().filterIsInstance<ThreadRow.Footer>().single()
        assertTrue(footer.cachedMore && footer.pending.isEmpty() && footer.hasMore)
        state.toggle(root)
        state.toggle(root)
        assertEquals((11L..25L).toList(), state.shown())
        state.moreReplies(1)
        assertEquals((11L..28L).toList(), state.shown())
        assertFalse(state.rows().filterIsInstance<ThreadRow.Footer>().single().hasMore)
        assertEquals(5, community.requestCount)
    }

    @Test fun locatingCachedReplyAndPostingAtLimitKeepEarlierRowsVisible() = runBlocking {
        val state = open(writable = true)
        directPage(11..20)
        state.toggle(state.roots.first())
        settle()
        val target = state.branches.getValue(1).page.rows[4]
        assertEquals(15L, target.id)
        community.ok("""{"comment":{"id":31,"html":"<p>回显</p>","parent_id":15}}""")
        state.submit("回复", target, "回显")
        assertEquals((11L..15L).toList() + 31L, state.shown())
        community.ok("""{"ancestors":[{"id":1}],"focus":{"id":20,"parent_id":1}}""")
        assertTrue(state.locate(20))
        assertEquals((11L..15L).toList() + listOf(31L, 20L), state.shown())
        state.moreReplies(1)
        assertEquals((11L..15L).toList() + 31L + (16L..20L), state.shown())
        assertEquals(5, community.requestCount)
    }

    @Test fun onlyRootExpandsAndNextClickResumesBoundedTraversal() = runBlocking {
        val state = longThread()
        val root = state.roots.single()
        assertEquals(6, root.threadCount())
        (2..5).forEach(::childOf)
        state.toggle(root)
        settle()
        assertEquals(6, community.requestCount)
        assertEquals(listOf(2L, 3L, 4L, 5L), (1..4).map { request().requestUrl!!.pathSegments[1].toLong() })
        val footer = state.rows().filterIsInstance<ThreadRow.Footer>().single()
        assertEquals(5, footer.visible)
        assertEquals(6L, footer.pending.single().id)
        state.toggle(root)
        assertEquals(1, state.rows().size)
        state.toggle(root)
        assertEquals(footer, state.rows().last())
        childOf(6)
        state.moreReplies(1)
        settle()
        val posts = state.rows().filterIsInstance<ThreadRow.Post>()
        assertEquals((1L..7L).toList(), posts.map { it.item.id })
        assertNull(posts[1].parent)
        assertEquals(2L, posts[2].parent?.id)
        assertTrue(state.rows().filterIsInstance<ThreadRow.Footer>().single().pending.isEmpty())
        assertEquals(7, community.requestCount)
    }

    @Test fun retryFailedDeepPageFromOnlyFooterWithoutRepeatingSuccesses() = runBlocking {
        val state = longThread()
        childOf(2)
        community.enqueue(MockResponse().setResponseCode(503))
        state.toggle(state.roots.single())
        settle()
        assertNotNull(state.branches.getValue(1).error)
        assertEquals(3L, state.branches.getValue(1).failedParent)
        assertEquals(2, state.rows().filterIsInstance<ThreadRow.Footer>().single().visible)
        community.ok("""{"items":[{"id":4,"parent_id":3,"root_id":1}]}""")
        state.moreReplies(1)
        settle()
        assertEquals(listOf("2","3","3"), (1..3).map { request().requestUrl!!.pathSegments[1] })
        assertNull(state.branches.getValue(1).error)
        assertEquals(3, state.rows().filterIsInstance<ThreadRow.Footer>().single().visible)
    }

    @Test fun directLikesCoalesceAndFailurePreservesPreviousCount() = runBlocking {
        val state = open(writable = true)
        val errors = mutableListOf<String>()
        community.ok("null")
        repeat(2) { state.like(state.roots.first(), errors::add) }
        settle()
        assertEquals(1, state.roots.first().up)
        assertEquals(3, community.requestCount)
        assertTrue(state.liking.isEmpty())
        community.enqueue(MockResponse().setResponseCode(503))
        state.like(state.roots.first(), errors::add)
        settle()
        assertEquals(1, errors.size)
        assertEquals(1, state.roots.first().up)
        community.ok("null")
        state.like(state.roots.first(), errors::add)
        settle()
        assertEquals(0, state.roots.first().up)
        assertEquals(0, state.roots.first().my_vote)
    }

    @Test fun lateContextCannotResurrectDeletedLeaf() = runBlocking {
        val state = open(writable = true)
        community.ok("""{"items":[{"id":11,"parent_id":1},{"id":12,"parent_id":1}]}""")
        state.toggle(state.roots.first())
        settle()
        assertEquals("/comments/1/replies", request().requestUrl!!.encodedPath)
        val leaf = state.branches.getValue(1).page.rows.first().copy(can = Permissions(true))
        community.enqueue(MockResponse().setBodyDelay(750, TimeUnit.MILLISECONDS).setBody(
            """{"code":200,"data":{"ancestors":[{"id":1}],"focus":{"id":11,"parent_id":1}}}"""))
        val locating = async { state.locate(11) }
        assertEquals("/comments/11/context", request().requestUrl!!.encodedPath)
        community.ok("null")
        state.submit("删除", leaf, "")
        assertFalse(locating.await())
        assertEquals(listOf(12L), state.branches.getValue(1).page.rows.map { it.id })
        assertTrue(11L in state.deleted)
    }

    @Test fun voteDuringAcknowledgementLeavesReadOnlyRetryAvailable() = runBlocking {
        val state = open(writable = true)
        community.ok("null")
        community.enqueue(MockResponse().setBodyDelay(750, TimeUnit.MILLISECONDS)
            .setBody("""{"code":200,"data":{"items":[{"id":13,"parent_id":1}]}}"""))
        state.submit("回复", state.roots.first(), "第二条")
        assertEquals("POST", request().method)
        assertEquals("GET", request().method)
        community.ok("null")
        state.submit("赞", state.roots.last(), "")
        assertEquals("PUT", request().method)
        settle()
        assertTrue(state.syncFailed)
        community.ok("""{"items":[{"id":13,"parent_id":1}]}""")
        state.retrySync()
        settle()
        assertEquals("GET", request().method)
        assertFalse(state.syncFailed)
        assertEquals(1, state.roots.last().up)
        assertEquals(13L, state.branches.getValue(1).page.rows.first().id)
    }

    @Test fun locatingMergesAncestorsWithoutDiscardingPreviewOrCursor() = runBlocking {
        val state = open()
        community.ok("""{"page":{"key":"/test"},"ancestors":[{"id":1},{"id":12,"parent_id":1}],
            "focus":{"id":21,"parent_id":12,"root_id":1}}""")
        state.locate(21)
        assertEquals("/comments/21/context", request().requestUrl!!.encodedPath)
        assertEquals(listOf(1L, 2L), state.roots.map { it.id })
        assertEquals(listOf(12L, 11L), state.branches.getValue(1).page.rows.map { it.id })
        assertTrue(state.branches.getValue(1).expanded)
        assertFalse(state.branches.getValue(12).expanded)
        assertEquals(21L, state.branches.getValue(12).page.rows.single().id)
        assertNull(state.pinned)
        assertEquals("roots", state.next)
    }

    @Test fun locatingOutsideFirstPageDoesNotScanOrDuplicateLaterRoots() = runBlocking {
        val state = open()
        community.ok("""{"ancestors":[{"id":9}],"focus":{"id":91,"parent_id":9}}""")
        state.locate(91)
        assertEquals(9L, state.pinned)
        assertEquals(3, community.requestCount)
        community.ok("""{"items":[{"id":9},{"id":10}]}""")
        state.load(more = true)
        settle()
        assertNull(state.pinned)
        assertEquals(1, state.roots.count { it.id == 9L })
        assertEquals(4, community.requestCount)
        assertTrue(state.branches.getValue(9).expanded)
    }

    @Test fun postingUnderReplyKeepsSiblingAndUpdatesOnlyTarget() = runBlocking {
        val state = open(writable = true)
        community.ok("""{"items":[{"id":11,"parent_id":1},{"id":12,"parent_id":1}]}""")
        state.toggle(state.roots.first())
        settle()
        assertEquals("/comments/1/replies", request().requestUrl!!.encodedPath)
        val target = state.branches.getValue(1).page.rows.first()
        community.ok("""{"comment":{"id":31,"html":"<p>已收到</p>","parent_id":11,"can":{"delete":true}}}""")
        state.submit("回复", target, "已收到")
        assertEquals("POST", request().method)
        assertEquals(6, state.total)
        assertTrue(state.branches.getValue(1).expanded)
        assertFalse(state.branches.getValue(11).expanded)
        assertEquals(3, state.roots.first().descendant_count)
        val row = state.branches.getValue(11).page.rows.single()
        assertEquals(31L, row.id)
        assertEquals(1, state.branches.getValue(1).page.rows.first().reply_count)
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
        assertEquals(2, state.roots.first().descendant_count)
        assertEquals(5, state.total)
        assertEquals(0, state.branches.getValue(1).page.rows.first().reply_count)
        assertEquals("roots", state.next)
        assertEquals(6, community.requestCount)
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

    /** 迟到的深层分页排在已阅读兄弟之前。再次展开仍要看到原先的两条直接回复。 */
    @Test fun collapsingMidBatchDoesNotEvictAnAlreadyShownSibling() = runBlocking {
        val state = open()
        val root = state.roots.first()
        community.ok("""{"items":[{"id":11,"parent_id":1,"reply_count":6},{"id":12,"parent_id":1}]}""")
        state.toggle(root)
        assertEquals("/comments/1/replies", request().requestUrl!!.encodedPath)
        assertEquals("/comments/11/replies", request().requestUrl!!.encodedPath)
        assertEquals(listOf(11L, 12L), state.shown())
        state.toggle(root)
        val replies = (21..26).joinToString(",") { """{"id":$it,"parent_id":11}""" }
        community.ok("""{"items":[$replies]}""")
        settle()
        assertTrue(state.shown().isEmpty())
        state.toggle(root)
        assertEquals(listOf(11L, 21L, 22L, 23L, 12L), state.shown())
        state.moreReplies(1)
        assertEquals(listOf(11L) + (21L..26L) + 12L, state.shown())
        assertEquals(4, community.requestCount)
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
        community.ok("""{"items":[{"id":11,"parent_id":1}],"next_cursor":"p2"}""")
        community.enqueue(MockResponse().setBody("""{"code":503}"""))
        state.toggle(state.roots.first())
        settle()
        assertNull(request().requestUrl!!.queryParameter("cursor"))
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

    @Test fun pagesContainingOnlyDuplicatesPauseAtTheLatestCursor() = runBlocking {
        val state = open()
        for (i in 1..3) directPage(11..11, "p$i")
        state.toggle(state.roots.first())
        settle()
        assertEquals(listOf(null, "p1", "p2"), (1..3).map { request().requestUrl!!.queryParameter("cursor") })
        assertNotNull(state.branches.getValue(1).error)
        assertEquals(listOf(11L), state.shown())
        directPage(12..20)
        state.moreReplies(1)
        settle()
        assertEquals("p3", request().requestUrl!!.queryParameter("cursor"))
        assertEquals((11L..15L).toList(), state.shown())
        assertNull(state.branches.getValue(1).error)
    }
}
