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
