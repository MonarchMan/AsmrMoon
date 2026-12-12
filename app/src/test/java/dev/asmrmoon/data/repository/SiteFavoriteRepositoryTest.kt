package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.domain.artworkUrls
import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SiteFavoriteRepositoryTest {
    private val server = MockWebServer()
    private val api = NetworkClient.site(OkHttpClient(), server.url("/").toString())
    private val library = SiteFavoriteRepository(api)
    private fun ok(data: String) = server.enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
    @After fun shutdown() = server.shutdown()

    /** 收藏失效与暂时无法访问分别处理，避免误导用户移除有效收藏。 */
    @Test fun missingAndForbiddenAreDifferent() = runBlocking {
        val row = MediaEntry("/track.mp3", MediaType.AUDIO)
        server.enqueue(MockResponse().setBody("""{"code":404}"""))
        assertTrue(library.inspectResource(row).unavailable)
        server.enqueue(MockResponse().setBody("""{"code":403}"""))
        assertThrows(dev.asmrmoon.data.remote.SiteError::class.java) { runBlocking { library.inspectResource(row) } }
        ok("""{"size":43}""")
        assertFalse(library.inspectResource(row.copy(unavailable = true)).unavailable)
    }

    @Test fun pinUsesEmptyPredecessorAndOldFirstItem() = runBlocking {
        val rows = listOf("/a.mp3", "/b.mp3", "/c.mp3").map { MediaEntry(it, MediaType.AUDIO) }
        ok("null")
        assertEquals(rows.last(), library.move(rows, 2, 0).first())
        val body = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
        assertEquals("", body["prev_path"].asString)
        assertEquals("/a.mp3", body["next_path"].asString)
    }

    @Test fun artworkOrderAndEncoding() {
        val settings = Artwork("https://example.org/img/", "https://example.org/default.jpg")
        val song = MediaEntry("/中文/A.B/a #1.mix.mp3", MediaType.AUDIO, "https://example.org/t.jpg")
        assertTrue(artworkUrls(settings, song).isEmpty())
        assertEquals(listOf(song.thumbnail, "https://example.org/img/A.B/a%20%231.mix.webp"),
            artworkUrls(settings, song.copy(path = "/中文/A.B/a #1.mix.mp4", kind = MediaType.VIDEO)))
        assertEquals(listOf("https://example.org/img/A.B/part.webp"),
            artworkUrls(settings, MediaEntry("/中文/A.B/part", MediaType.FOLDER, "https://example.org/img/A.B.webp")))
        assertEquals(listOf("https://example.org/img/A.B/part/one.webp"),
            artworkUrls(settings, MediaEntry("/中文/A.B/part/one.m3u8", MediaType.HLS, "https://example.org/img/A.B.webp")))
        assertTrue(artworkUrls(null, MediaEntry("/中文/A.B/part", MediaType.FOLDER)).isEmpty())
        assertEquals(listOf("https://example.org/img/A.B.webp"), artworkUrls(settings, MediaEntry("/中文/A.B", MediaType.FOLDER)))
        assertTrue(artworkUrls(settings, MediaEntry("/中文", MediaType.FOLDER)).isEmpty())
    }

    @Test fun pageUsesLastServerIdIncludingHiddenRows() = runBlocking {
        ok("""{"content":[{"id":81,"type":1,"path":"/folder"},{"id":20,"path":"/a.mp3"},{"id":17,"path":"/a.txt"}],"has_more":true}""")
        val first = library.page(0)
        assertEquals(listOf(MediaType.FOLDER, MediaType.AUDIO), first.entries.map { it.kind })
        assertEquals(17L, first.next)
        server.takeRequest()
        ok("""{"content":null,"has_more":false}""")
        assertNull(library.page(first.next!!).next)
        assertEquals("/api/favorite/list?cursor=17&page_size=50", server.takeRequest().path)
    }

    @Test fun statusAddAndRemoveUseFullPathAndFreshSign() = runBlocking {
        val item = MediaEntry("/a/b.mp3", MediaType.AUDIO)
        ok("""{"favorited":["/a/b.mp3"]}""")
        assertTrue(library.contains(item.path))
        assertEquals("/api/favorite/status", server.takeRequest().path)
        ok("""{"sign":"fresh","size":123}""")
        ok("null")
        library.change(item, true)
        assertEquals("/api/fs/get", server.takeRequest().path)
        val request = server.takeRequest()
        assertEquals("/api/favorite/add", request.path)
        val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertEquals(3, body["type"].asInt)
        assertEquals(item.path, body["path"].asString)
        assertEquals("fresh", body["sign"].asString)
        ok("null")
        library.change(item, false)
        assertEquals("/api/favorite/remove", server.takeRequest().path)
    }

    @Test fun permissionErrorDoesNotLookLikeEmptyFavorites() {
        server.enqueue(MockResponse().setBody("""{"code":403,"data":null}"""))
        assertEquals(403, assertThrows(SiteError::class.java) { runBlocking { library.page(0) } }.status)
    }

    @Test fun listeningAcceptsFractionalSeconds() = runBlocking {
        ok("""{"tier":2,"tier_name_zh":"等级二","actual_played_seconds":90.125,"played_seconds":120.75,"next_threshold":3600}""")
        val stats = api.listening().checked()
        assertEquals(90.125, stats.actual_played_seconds!!, 0.001)
        assertEquals(120.75, stats.played_seconds!!, 0.001)
        assertEquals("等级二", stats.tier_name_zh)
        assertEquals("/api/me/listening", server.takeRequest().path)
    }
}
