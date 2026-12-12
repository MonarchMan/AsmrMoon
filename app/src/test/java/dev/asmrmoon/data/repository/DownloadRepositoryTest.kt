package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class DownloadRepositoryTest {
    /** 目录归档包含二级目录、附属文本及跨页条目。媒体服务器不会收到站点授权头。 */
    @Test fun pagedFolderPreservesStructure() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) { server.enqueue(MockResponse().setBody("""{"code":200,"data":$body}""")) }
            val client = mediaClient { it }
            val exports = DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), client)
            reply("""{"total":41,"content":[{"name":"artist","is_dir":true}]}""")
            reply("""{"total":41,"content":[{"name":"notes.txt"}]}""")
            reply("""{"raw_url":"https://cdn.example/readme"}""")
            reply("""{"total":1,"content":[{"name":"track.mp3"}]}""")
            reply("""{"raw_url":"https://cdn.example/audio"}""")
            val out = ByteArrayOutputStream()
            exports.write(MediaEntry("/series", MediaType.FOLDER), out, {}, {})
            val files = contents(out)
            assertEquals(setOf("artist/", "notes.txt", "artist/track.mp3"), files.keys)
            assertEquals("/audio", files["artist/track.mp3"])
            assertTrue(server.takeRequest().body.readUtf8().contains("\"page\":1"))
            assertTrue(server.takeRequest().body.readUtf8().contains("\"page\":2"))
        }
    }

    /** 相对清单与共享分片只读一次，签名地址不会出现在离线清单。 */
    @Test fun hlsReferencesAreLocalAndShared() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{"raw_url":"https://cdn.example/master"}}"""))
            val reads = mutableListOf<String>()
            val client = mediaClient { path ->
                reads += path
                when (path) {
                    "/master" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nchild/playlist?token=example"
                    "/child/playlist" -> "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4?t=1\"\n#EXTINF:1,\nvideo.ts?t=2\n#EXTINF:1,\nvideo.ts?t=2\n#EXT-X-ENDLIST"
                    else -> path
                }
            }
            val out = ByteArrayOutputStream()
            DownloadRepository(NetworkClient.site(OkHttpClient(),server.url("/").toString()), client)
                .write(MediaEntry("/live.m3u8", MediaType.HLS), out, {}, {})
            val files = contents(out)
            val nested = files.getValue("index.m3u8").lines().last()
            assertTrue(files.containsKey(nested))
            val manifest = files.getValue(nested)
            assertFalse(manifest.contains('?'))
            val segment = manifest.lines().first { it.endsWith(".ts") }
            assertEquals("/child/video.ts", files[nested.substringBeforeLast('/') + "/" + segment])
            assertEquals(1, reads.count { it == "/child/video.ts" })
        }
    }

    @Test fun rejectsUnsafeArchivePaths() {
        listOf("", ".", "..", "../music", "a\\b", "a/b", "\u0000track").forEach { assertFalse(safeDownloadName(it)) }
        assertTrue(safeDownloadName("雨声 02.mp3"))
    }

    private fun mediaClient(body: (String) -> String) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertNull(request.header("Authorization"))
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body(request.url.encodedPath).toResponseBody()).build()
    }.build()

    private fun contents(out: ByteArrayOutputStream) = ZipInputStream(out.toByteArray().inputStream()).use { zip ->
        buildMap { while (true) { val entry = zip.nextEntry ?: break; put(entry.name, zip.readBytes().decodeToString()) } }
    }
}
