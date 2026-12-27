package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.util.childPath
import dev.asmrmoon.util.classify
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MediaRepositoryTest {
    private val server = MockWebServer()
    private val repository = MediaRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()))
    private fun reply(data: String) {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
    }

    @After fun shutdown() = server.shutdown()

    @Test fun directoryHidesDocumentsButCountsServerRows() = runBlocking {
        reply("""{"total":41,"content":[{"name":"README.md"},{"name":"中文音声","is_dir":true,"modified":"2026-12-10T00:00:00Z"}]}""")
        val page = repository.browse("/", "", 1)
        assertEquals(listOf(MediaEntry("/中文音声", MediaType.FOLDER, modified = "2026-12-10T00:00:00Z")), page.entries)
        assertTrue(page.hasMore)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/fs/list", request.path)
        assertNull(request.getHeader("Authorization"))
        assertEquals("/", JsonParser.parseString(request.body.readUtf8()).asJsonObject["path"].asString)
    }

    @Test fun updateListingHonorsServerPageLimitEvenWhenAllRowsAreFiltered() = runBlocking {
        reply("""{"total":3,"per_page":2,"content":[{"name":"cover.jpg"},{"name":"readme.md"}]}""")
        val first = repository.browse("/English", "", 1, directoryPageSize = 500)
        assertTrue(first.entries.isEmpty())
        assertTrue(first.hasMore)
        assertEquals(500, JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject["per_page"].asInt)
        reply("""{"total":3,"per_page":2,"has_more":false,"content":[{"name":"A","is_dir":true}]}""")
        val last = repository.browse("/English", "", 2, directoryPageSize = 500)
        assertFalse(last.hasMore)
        assertEquals("/English/A", last.entries.single().path)
    }

    @Test fun searchPreservesSpacesAndUsesParent() = runBlocking {
        reply("""{"total":1,"content":[{"name":" 试听 🪡.mp4.M3U8","parent":"/中文音声/作者/"},{"name":"outside.mp4","parent":"/中文音声2"}]}""")
        val result = repository.browse("/中文音声", "  试听 ", 1)
        assertEquals(MediaEntry("/中文音声/作者/ 试听 🪡.mp4.M3U8", MediaType.HLS), result.entries.single())
        assertFalse(result.hasMore)
        val request = server.takeRequest()
        assertEquals("/api/fs/search", request.path)
        val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertEquals("试听", json["keywords"].asString)
        assertEquals("/中文音声", json["parent"].asString)
    }

    @Test fun filteredSearchKeepsParentAndKindOnLaterPages() = runBlocking {
        for ((kind, code) in listOf(SearchKind.ALL to 0, SearchKind.FOLDERS to 1, SearchKind.FILES to 2)) {
            reply("""{"total":82,"content":[{"name":"notes.txt","parent":"/English"}]}""")
            val result = repository.browse("/English", "rain", 2, kind)
            assertTrue(result.entries.isEmpty())
            assertTrue(result.hasMore)
            val body = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals("/English", body["parent"].asString)
            assertEquals(code, body["scope"].asInt)
            assertEquals(2, body["page"].asInt)
        }
    }

    @Test fun businessErrorIsNotAnEmptyDirectory() {
        server.enqueue(MockResponse().setBody("""{"code":403,"message":"denied","data":null}"""))
        val error = assertThrows(SiteError::class.java) { runBlocking { repository.browse("/", "", 1) } }
        assertEquals(403, error.status)
    }

    @Test fun emptyDirectoryIsValid() = runBlocking {
        reply("""{"total":0,"content":null}""")
        assertTrue(repository.browse("/", "", 1).entries.isEmpty())
    }

    @Test fun identifiesPlayableTypesAndNormalizesOnlySeparators() {
        assertEquals("/a.mp3", childPath("/", "a.mp3"))
        assertEquals("/目录/ a #1.FLAC", childPath("目录/", " a #1.FLAC"))
        assertEquals(MediaType.AUDIO, classify("a.FLAC", false))
        assertEquals(MediaType.VIDEO, classify("a.mp4", false))
        assertEquals(MediaType.FOLDER, classify("a.mp4", true))
        assertNull(classify("a.mp4.jpg", false))
    }
}
