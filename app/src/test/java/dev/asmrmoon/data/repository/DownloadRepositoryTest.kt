package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import dev.asmrmoon.data.local.validatePlaylist

class DownloadRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    /** 阻塞中的网络调用也要随任务取消，不能等到 30 秒读取超时才释放下载名额。 */
    @Test fun pausingCancelsActiveMediaRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{"raw_url":"https://cdn.example/audio"}}"""))
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Boolean>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                started.complete(Unit)
                val deadline = System.nanoTime() + 5_000_000_000L
                while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(10)
                cancelled.complete(chain.call().isCanceled())
                throw java.io.IOException()
            }.build()
            val repo = DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), client)
            val worker = launch(Dispatchers.IO) {
                retryDownload { repo.transfer("/audio.mp3", File(temp.root, "part"), {}) { _, _ -> } }
            }
            withTimeout(3_000) {
                started.await()
                worker.cancelAndJoin()
                assertTrue(cancelled.await())
            }
        }
    }

    /** 离线清单不得指向远程资源。 */
    @Test fun offlinePlaylistRejectsExternalLinks() {
        val file = temp.newFile("index.m3u8")
        file.writeText("#EXTM3U\nhttps://example.org/a.ts\n#EXT-X-ENDLIST")
        assertThrows(ExportProblem::class.java) { validatePlaylist(file) }
    }

    /** Range 对应原实体才可追加。服务器忽略 Range 时必须重写文件。 */
    @Test fun resumeOrRestart() = runBlocking {
        MockWebServer().use { server ->
            for (partial in listOf(true, false)) {
                server.enqueue(MockResponse().setBody("""{"code":200,"data":{"raw_url":"https://cdn.example/audio"}}"""))
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals("bytes=3-", request.header("Range"))
                    assertEquals("\"tag\"", request.header("If-Range"))
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
                        .code(if (partial) 206 else 200).header("Content-Range", "bytes 3-5/6")
                        .body((if (partial) "def" else "abcdef").toResponseBody()).build()
                }.build()
                val file = File(temp.root, "part")
                file.writeText("abc")
                File(temp.root, "part.etag").writeText("\"tag\"")
                DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), client)
                    .transfer("/audio.mp3", file, {}) { _, _ -> }
                assertEquals("abcdef", file.readText())
            }
        }
    }

    /** 订阅和普通账号浏览使用相同的权限。站点缩小页长或整页受限，不能漏读后面的作品。 */
    @Test fun subscriptionListsOrdinaryPagesAndSkipsPrivateBranches() = runBlocking {
        MockWebServer().use { server ->
            val api = NetworkClient.site(OkHttpClient(), server.url("/").toString())
            val client = DownloadRepository(api, OkHttpClient())
            fun reply(data: String) {
                server.enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
            }
            reply("""{"per_page":2,"total":4,"content":[{"name":"locked","is_dir":true,"locked":{"reason":"password"}},{"name":"unlocked","is_dir":true}]}""")
            reply("""{"per_page":2,"total":4,"has_more":true,"content":[{"name":"restricted","is_dir":true},{"name":"album","is_dir":true}]}""")
            reply("""{"has_more":false,"content":[{"name":"a.mp3"}]}""")
            server.enqueue(MockResponse().setBody("""{"code":403}"""))
            reply("""{"total":1,"content":[{"name":"b.mp4"}]}""")
            val files = mutableListOf<String>()
            client.walk(MediaEntry("/artist", MediaType.FOLDER), {}, subscriptionProtected = { it == "/artist/unlocked" }) {
                path, folder, _ -> if (!folder) files.add(path)
            }
            assertEquals(listOf("/artist/a.mp3", "/artist/album/b.mp4"), files)
            assertEquals(5, server.requestCount)
            val paths = List(server.requestCount) {
                val request = com.google.gson.JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
                assertFalse(request["refresh"].asBoolean)
                assertEquals("", request["password"].asString)
                request["path"].asString
            }
            assertEquals(listOf("/artist", "/artist", "/artist", "/artist/restricted", "/artist/album"), paths)
        }
    }

    /** 订阅根拒绝访问、子目录未翻完、空尾页和手动目录读取失败，都不能按完整快照提交。 */
    @Test fun deniedRootAndPartialSnapshotsFail() = runBlocking {
        MockWebServer().use { server ->
            val client = DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), OkHttpClient())
            val root = MediaEntry("/artist", MediaType.FOLDER)
            val denied = """{"code":403}"""
            val folder = """{"code":200,"data":{"content":[{"name":"dir","is_dir":true}]}}"""
            val page = """{"code":200,"data":{"has_more":true,"content":[{"name":"a.wav"}]}}"""
            suspend fun fail(vararg responses: String, manual: Boolean = false): Throwable? {
                for (response in responses) server.enqueue(MockResponse().setBody(response))
                return runCatching {
                    client.walk(root, {}, subscriptionProtected = if (manual) null else { _ -> false }) { _, _, _ -> }
                }.exceptionOrNull()
            }
            assertTrue(fail(denied) is SiteError)
            assertTrue(fail(folder, page, denied) is SiteError)
            assertTrue(fail(page, """{"code":200,"data":{"content":[]}}""") is ExportProblem)
            assertTrue(fail(folder, denied, manual = true) is SiteError)
        }
    }

    /** 目录包含二级目录、附属文本及跨页条目。媒体服务器不会收到站点授权头。 */
    @Test fun pagedFolderPreservesStructure() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) { server.enqueue(MockResponse().setBody("""{"code":200,"data":$body}""")) }
            val client = mediaClient { it }
            val exports = DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), client)
            reply("""{"total":41,"content":[{"name":"artist","is_dir":true}]}""")
            reply("""{"total":41,"content":[{"name":"notes.txt"}]}""")
            reply("""{"raw_url":"https://cdn.example/readme"}""")
            reply("""{"total":1,"content":[{"name":"track.mp3","size":6,"modified":"2026-12-18T08:00:00+08:00"}]}""")
            reply("""{"raw_url":"https://cdn.example/audio"}""")
            val files = mutableMapOf<String, String>()
            exports.walk(MediaEntry("/series", MediaType.FOLDER), {}) { path, folder, info ->
                if (path.endsWith("track.mp3")) assertEquals(SourceInfo.from(6, "2026-12-18T00:00:00Z"), info)
                val key = path.removePrefix("/series/")
                if (folder) files["$key/"] = "" else {
                    val file = File(temp.root, key)
                    exports.transfer(path, file, {}) { _, _ -> }
                    files[key] = file.readText()
                }
            }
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
            val reads = java.util.concurrent.CopyOnWriteArrayList<String>()
            val client = mediaClient { path ->
                reads += path
                when (path) {
                    "/master" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nchild/playlist?token=example"
                    "/child/playlist" -> "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4?t=1\"\n#EXTINF:1,\nvideo.ts?t=2\n#EXTINF:1,\nvideo.ts?t=2\n#EXT-X-ENDLIST"
                    else -> path
                }
            }
            val out = File(temp.root, "stream")
            DownloadRepository(NetworkClient.site(OkHttpClient(),server.url("/").toString()), client)
                .transfer("/live.m3u8", out, {}) { _, _ -> }
            val files = validatePlaylist(File(out, "index.m3u8")).associate { it.relativeTo(out).path to it.readText() }
            val nested = files.getValue("index.m3u8").lines().last()
            assertTrue(files.containsKey(nested))
            val manifest = files.getValue(nested)
            assertFalse(manifest.contains('?'))
            val segment = manifest.lines().first { it.endsWith(".ts") }
            assertEquals("/child/video.ts", files[nested.substringBeforeLast('/') + "/" + segment])
            assertEquals(1, reads.count { it == "/child/video.ts" })
        }
    }

    /** 签名变化时复用已完成分片，路径、长度或清单变化则重新下载。 */
    @Test fun hlsResumeRevalidatesPlanAndParts() = runBlocking {
        MockWebServer().use { server ->
            val reads = java.util.concurrent.CopyOnWriteArrayList<String>()
            var token = 1
            var second = "b"
            val client = mediaClient { path ->
                reads.add(path)
                when (path) {
                    "/master" -> "#EXTM3U\n#EXTINF:1,\na.ts?sign=$token\n#EXTINF:1,\n$second.ts\n#EXT-X-ENDLIST"
                    else -> path
                }
            }
            val repository = DownloadRepository(NetworkClient.site(OkHttpClient(), server.url("/").toString()), client)
            val out = File(temp.root, "part")
            suspend fun load() {
                server.enqueue(MockResponse().setBody("""{"code":200,"data":{"raw_url":"https://cdn.example/master?sign=$token"}}"""))
                repository.transfer("/x.m3u8", out, {}) { _, _ -> }
            }
            load()
            token++
            load()
            assertEquals(1, reads.count { it == "/a.ts" })
            out.walk().first { it.extension == "ts" && it.readText() == "/b.ts" }.writeText("!")
            load()
            assertEquals(2, reads.count { it == "/b.ts" })
            assertEquals(1, reads.count { it == "/a.ts" })
            second = "c"
            load()
            assertEquals(2, reads.count { it == "/a.ts" })
            assertEquals(1, reads.count { it == "/c.ts" })
            assertEquals(3, validatePlaylist(File(out, "index.m3u8")).size)
        }
    }

    /** 只刷新一次过期签名。退避上限与永久错误分开验证，无需真实等待。 */
    @Test fun retryBoundaries() = runBlocking {
        val delays = mutableListOf<Long>()
        var calls = 0
        val error = runCatching {
            retryDownload(sleep = { delays.add(it) }) {
                calls++
                throw MediaFailure(if (calls == 1) 403 else 503)
            }
        }.exceptionOrNull()
        assertEquals(503, (error as MediaFailure).code)
        assertEquals(5, calls)
        assertEquals(listOf(1000L, 2000L, 4000L), delays)
        for ((failure, count) in listOf(MediaFailure(403) to 2, MediaFailure(404) to 1,
            ExportProblem("无效清单") to 1, dev.asmrmoon.data.remote.SiteError(403) to 1)) {
            calls = 0
            runCatching { retryDownload(sleep = {}) { calls++; throw failure } }
            assertEquals(count, calls)
        }
    }

    /** 普通文件收到站点摘要时必须核验内容，错误摘要不能通过。 */
    @Test fun checksHashWhenProvided() {
        val file = temp.newFile("digest")
        file.writeText("abc")
        val sink = dev.asmrmoon.data.local.DownloadSink.Private(file)
        val hashes = com.google.gson.JsonObject().apply { addProperty("md5", "900150983cd24fb0d6963f7d28e17f72") }
        verifyHash(sink, hashes) {}
        file.writeText("adc")
        assertThrows(ExportProblem::class.java) { verifyHash(sink, hashes) {} }
        verifyHash(sink, null) {}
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

}
