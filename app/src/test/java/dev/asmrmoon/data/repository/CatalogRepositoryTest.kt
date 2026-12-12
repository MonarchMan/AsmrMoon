package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CatalogRepositoryTest {
    private val server = MockWebServer()
    private val store = object : SessionStore {
        override val clientId = "catalog-test"
        override fun read(): String? = null
        override fun write(token: String?) = Unit
    }
    private val catalog = CatalogRepository(AccountRepository(OkHttpClient(), store, server.url("/").toString()))

    @After fun shutdown() = server.shutdown()

    @Test fun detailsStripCredentialsAndRespectRefreshAndClear() = runBlocking {
        for (size in 1..3) {
            server.enqueue(MockResponse().setBody(
                """{"code":200,"data":{"size":$size,"raw_url":"https://example.org/temp","sign":"short-lived"}}"""
            ))
        }
        val path = "/中文音声/作者/作品.mp3"
        val first = catalog.details(path)
        assertNull(first.rawUrl)
        assertNull(first.sign)
        assertEquals(1L, first.size)
        assertSame(first, catalog.details(path))
        assertEquals(2L, catalog.details(path, force = true).size)
        catalog.clear()
        assertEquals(3L, catalog.details(path).size)
        assertEquals(3, server.requestCount)
    }

    @Test fun taggedResultsPreserveSiteTypesAndIgnoreDocuments() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":[
            {"path":"/系列","type":1},
            {"path":"/音频.mp3","type":3},
            {"path":"/视频.m3u8","type":2},
            {"path":"/说明.txt"}
        ]}"""))
        assertEquals(listOf(MediaType.FOLDER, MediaType.AUDIO, MediaType.HLS), catalog.tagged(4).map { it.kind })
        assertEquals("4", server.takeRequest().requestUrl?.queryParameter("label_id"))
        assertEquals(3, catalog.tagged(4).size)
        assertEquals(1, server.requestCount)
        server.enqueue(MockResponse().setBody("""{"code":200,"data":[]}"""))
        assertTrue(catalog.tagged(4, force = true).isEmpty())
        assertEquals(2, server.requestCount)
    }
}
