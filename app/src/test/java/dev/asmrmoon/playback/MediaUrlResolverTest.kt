package dev.asmrmoon.playback

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.newDeviceId
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MediaUrlResolverTest {
    private val server = MockWebServer()
    private val resolver = MediaUrlResolver(NetworkClient.site(OkHttpClient(), server.url("/").toString()))
    private fun reply(data: String) {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
    }

    @After fun shutdown() = server.shutdown()

    /** 本机标识和原文件地址不发送给站点，即便调用方走错了播放入口。 */
    @Test fun deviceAndExternalReferencesNeverReachTheSite() {
        for (id in listOf(newDeviceId(), "content://sample/document/1", "file:///media/a.mp3")) {
            reply("{}")
            assertThrows(IOException::class.java) { runBlocking { resolver.resolve(id) } }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun resolvesOnEveryPlayAndPreservesSignature() = runBlocking {
        val path = "/中文音声/1 + 2.mp3"
        for (url in listOf("https://example.org/1%20%2B%202?sign=x%2By=:0&a=2", "https://example.org/new")) {
            reply("""{"raw_url":"$url"}""")
            assertEquals(url, resolver.resolve(path))
            assertEquals(if ("?sign=" in url) "x+y=:0" else null, resolver.signature(path))
            val request = server.takeRequest()
            assertEquals("/api/fs/get", request.path)
            assertEquals(path, JsonParser.parseString(request.body.readUtf8()).asJsonObject["path"].asString)
        }
    }

    @Test fun restrictedTrackIsNotTreatedAsAnExpiredLink() {
        server.enqueue(MockResponse().setBody("""{"code":403,"message":"insufficient membership tier","data":null}"""))
        val error = assertThrows(SiteError::class.java) { runBlocking { resolver.resolve("/restricted.mp3") } }
        assertEquals(403, error.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun missingOrInsecureUrlFailsBeforePlayback() {
        for (json in listOf("{}", """{"raw_url":"http://example.org/audio"}""")) {
            reply(json)
            assertThrows(IOException::class.java) { runBlocking { resolver.resolve("/test.mp3") } }
        }
    }
}
