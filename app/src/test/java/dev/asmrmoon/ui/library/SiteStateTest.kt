package dev.asmrmoon.ui.library

import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 真正走收藏接口解析，校验分页、刷新和单条查询共享的状态。 */
class SiteStateTest {
    private val server = MockWebServer()
    private val api = NetworkClient.site(OkHttpClient(), server.url("/").toString())
    private fun CoroutineScope.state() = SiteState(this, SiteFavoriteRepository(api)) { _, _ -> }

    private fun page(id: Int, path: String, more: Boolean = false) {
        val type = if (path.contains('.')) 3 else 1
        server.enqueue(MockResponse().setBody("""{"code":200,"data":{"content":[{"id":$id,"type":$type,"path":"$path"}],"has_more":$more}}"""))
    }
    private suspend fun SiteState.await() = withTimeout(4_000) { list.first { !it.loading } }
    @After fun close() = server.shutdown()

    /** 单项取消就地更新，不弹窗、不提示成功。请求中连续点击不能变成反向添加。 */
    @Test fun directRemovalOnlySendsOneRequestForRepeatedTaps() = runBlocking {
        val site = state()
        page(7, "/song.mp3")
        site.load()
        val row = site.await().entries.single()
        server.enqueue(MockResponse().setBody("""{"code":200}"""))
        site.toggle(row, liked = true)
        assertNull(site.action.value)
        assertTrue(row.path in site.removing)
        assertEquals(false, site.membership.value[row.path])
        site.toggle(row, liked = false)
        site.toggle(row, liked = true)
        withTimeout(4000) { site.list.first { it.entries.isEmpty() } }
        assertNull(site.action.value)
        assertNull(site.notice.value)
        assertTrue(site.removing.isEmpty())
        assertEquals(2, server.requestCount)
        assertEquals(listOf("/api/favorite/list", "/api/favorite/remove"),
            List(2) { server.takeRequest().requestUrl?.encodedPath })
    }

    /** 站点拒绝移除时仍保留原目录、爱心和本地收藏，并给出非阻塞提示。 */
    @Test fun failedRemovalRestoresHeartAndLeavesBothSourcesUntouched() = runBlocking {
        var localWrites = 0
        val site = SiteState(this, SiteFavoriteRepository(api)) { _, _ -> localWrites++ }
        page(9, "/album")
        site.load()
        val before = site.await()
        val folder = before.entries.single()
        server.enqueue(MockResponse().setBody("""{"code":403}"""))
        site.toggle(folder, liked = true, localSaved = true)
        assertTrue(folder.path in site.removing)
        withTimeout(4000) { site.notice.first { it != null } }
        assertNull(site.action.value)
        assertTrue(site.removing.isEmpty())
        assertEquals(before, site.list.value)
        assertEquals(true, site.membership.value[folder.path])
        assertEquals(0, localWrites)
    }

    /** 点击时为空心，之后站点查询返回已收藏，也只能补齐本地收藏。 */
    @Test fun newerSiteStatusNeverTurnsAnAddIntoRemoval() = runBlocking {
        val writes = mutableListOf<Boolean>()
        val site = SiteState(this, SiteFavoriteRepository(api)) { _, value -> writes.add(value) }
        val item = dev.asmrmoon.model.MediaEntry("/a.mp3", dev.asmrmoon.model.MediaType.AUDIO)
        server.enqueue(MockResponse().setBody("""{"code":200,"data":{"favorited":["/a.mp3"]}}"""))
        site.toggle(item, liked = false, localSaved = false)
        withTimeout(4000) { site.action.first { it?.saved == true } }
        assertTrue(writes.isEmpty())
        page(1, item.path)
        site.confirm()
        withTimeout(4000) { site.list.first { it.pages == 1 } }
        assertEquals(listOf(true), writes)
        assertEquals(listOf("/api/favorite/status", "/api/favorite/list"),
            List(2) { server.takeRequest().requestUrl?.encodedPath })
    }

    /** 删除分页边界上的作品需从第一页重新取游标，下一页沿用新边界。 */
    @Test fun removingTheCursorRefreshesBeforePagingAgain() = runBlocking {
        val site = state()
        page(7, "/song.mp3", more = true)
        site.load()
        val row = site.await().entries.single()
        server.enqueue(MockResponse().setBody("""{"code":200}"""))
        page(5, "/new.mp3", more = true)
        site.toggle(row, liked = true)
        withTimeout(4000) { site.list.first { it.cursor == 5L } }
        assertEquals("/new.mp3", site.list.value.entries.single().path)
        assertEquals(false, site.membership.value[row.path])
        assertNull(site.notice.value)
    }

    @Test fun refreshFollowsNewCursorsUntilTheOldGroupIsAvailable() = runBlocking {
        val site = state()
        page(1, "/album/song.mp3", true)
        page(2, "/album")
        site.load()
        site.await()
        site.load()
        assertEquals(2, site.await().pages)
        page(9, "/new.mp3", true)
        page(1, "/album/song.mp3", true)
        page(2, "/album")
        site.load(true, "/album")
        val result = site.await()
        assertEquals(3, result.pages)
        assertEquals("/album", result.entries.last().path)
        assertNull(result.cursor)
    }

    @Test fun onlyTheLastUnfilteredPageCanClearExistingHearts() = runBlocking {
        val site = state()
        page(1, "/old.mp3")
        site.load()
        site.await()
        page(2, "/new.mp3")
        site.filter("author")
        site.await()
        assertEquals(true, site.membership.value["/old.mp3"])
        page(2, "/new.mp3", true)
        site.filter(null)
        site.await()
        assertEquals(true, site.membership.value["/old.mp3"])
        page(3, "/last.mp3")
        site.load()
        site.await()
        assertEquals(false, site.membership.value["/old.mp3"])
        assertEquals(true, site.membership.value["/new.mp3"])
        assertEquals(true, site.membership.value["/last.mp3"])
    }

    /** 两个导航条目交替成为前台。作者条件与列表同步恢复，分组跨页也只请求当前作者。 */
    @Test fun enteringAnotherFavoritePageRestoresItsOwnAuthorAndGroup() = runBlocking {
        val site = state()
        val author = "作者 #1"
        page(6, "/album/song.mp3")
        site.enter(selectedAuthor = author)
        assertEquals(author, site.await().author)
        site.enter(selectedAuthor = author)
        assertFalse(site.list.value.loading)

        page(5, "/other.mp3")
        site.enter()
        assertNull(site.list.value.author)
        assertTrue(site.list.value.entries.isEmpty())
        assertEquals("/other.mp3", site.await().entries.single().path)

        page(4, "/album/song.mp3", more = true)
        page(3, "/album")
        site.enter("/album", author)
        val restored = site.await()
        assertEquals(author, restored.author)
        assertEquals(listOf("/album/song.mp3", "/album"), restored.entries.map { it.path })
        assertEquals(4, server.requestCount)
        assertEquals(listOf(author, null, author, author),
            List(4) { server.takeRequest().requestUrl!!.queryParameter("author") })
    }

    /** 刷新第二页失败时保留原顺序，恢复后用暂存的新第一页，不再重发它。 */
    @Test fun resumePartialRefreshFromItsFailedCursor() = runBlocking {
        val site = state()
        page(1, "/a.mp3", true)
        page(2, "/b.mp3")
        site.load()
        site.await()
        site.load()
        val old = site.await()
        page(3, "/c.mp3", true)
        server.enqueue(MockResponse().setResponseCode(503))
        site.load(true)
        val failed = site.await()
        assertNotNull(failed.error)
        assertEquals(old.entries, failed.entries)
        assertFalse(failed.canReorder(old.entries, null))
        page(2, "/b.mp3")
        site.retryOrRefresh(null)
        val recovered = site.await()
        assertEquals(listOf("/c.mp3", "/b.mp3"), recovered.entries.map { it.path })
        assertEquals(listOf("0","1","0","3","3"), List(5) { server.takeRequest().requestUrl!!.queryParameter("cursor") })
    }

    @Test fun orderConflictFetchesLatestOrderWithoutReplayingMove() = runBlocking {
        val site = state()
        page(1, "/a.mp3", true)
        page(2, "/b.mp3")
        site.load()
        site.await()
        site.load()
        val rows = site.await().entries
        server.enqueue(MockResponse().setBody("""{"code":409}"""))
        page(2, "/b.mp3", true)
        page(1, "/a.mp3")
        site.move(rows.last(), -1, rows)
        withTimeout(4000) { site.list.first { !it.loading && it.entries == rows.reversed() } }
        assertEquals(5, server.requestCount)
    }

    @Test fun inspectionDuringAppendIsNotRevertedBySlowerPage() {
        val row = dev.asmrmoon.model.MediaEntry("/a.mp3", dev.asmrmoon.model.MediaType.AUDIO)
        val base = SiteList(listOf(row), 1, pages = 1)
        val read = FavoriteRead(base, false, null, 1)
        read.append(dev.asmrmoon.data.repository.SavedPage(listOf(row.copy(path = "/b.mp3")), null))
        val current = base.copy(entries = listOf(row.copy(unavailable = true)))
        assertTrue(read.result(current).entries.first().unavailable)
    }
}
