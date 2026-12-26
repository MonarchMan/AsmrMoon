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
}
