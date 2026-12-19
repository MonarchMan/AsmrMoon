package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.domain.*
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 附件只能按用户选择读取，账号、目录和离线边界必须在发出请求前检查。 */
class AttachmentsTest {
    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build()
    private val files = mutableMapOf<String, Offline>()
    private var offline = false
    private val repo = AttachmentRepository(NetworkClient.site(client, server.url("/").toString()), client,
        { null }, { offline }, { files }, { "本地字幕".byteInputStream() })

    @After fun shutdown() = server.shutdown()

    @Test fun onlyPlainTextImagesAndSidecars() {
        assertEquals(AttachmentKind.IMAGE, attachmentKind("/合集/封面.JpEg"))
        assertEquals(AttachmentKind.TEXT, attachmentKind("/合集/说明.md"))
        for (path in listOf("/视频.mov", "/脚本.html", "/图片.svg", "/目录.txt/说明", "/图.png.exe")) {
            assertNull(attachmentKind(path))
        }
        for (name in listOf("第1集.srt", "第1集.zh-Hans.VTT", "第1集.zh.en.ass")) {
            assertTrue(subtitleFor("/A/第1集.mp4", "/A/$name"))
        }
        for (path in listOf("/B/第1集.srt", "/A/第1集2.srt", "/A/第1集.txt", "/A/子/第1集.srt")) {
            assertFalse(subtitleFor("/A/第1集.mp4", path))
        }
    }

    @Test fun textEncodingsAndByteLimit() {
        val value = "你好，晚安"
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16, Charset.forName("GB18030"))) {
            assertEquals(value, attachmentText(value.toByteArray(charset)))
        }
        assertEquals(value, attachmentText("\uFEFF$value".toByteArray()))
        assertThrows(IllegalArgumentException::class.java) { attachmentText(byteArrayOf(0, 1, 2)) }
        assertArrayEquals(ByteArray(4), ByteArrayInputStream(ByteArray(4)).readAttachment(4) {})
        val long = ByteArrayInputStream(ByteArray(100))
        assertThrows(AttachmentProblem::class.java) { long.readAttachment(4) {} }
        assertEquals(95, long.available())
    }

    @Test fun scanSkipsFoldersLockedUnsafeAndDuplicateRows() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":{"total":105,"content":[{"name":"影片.mp4"}]}}"""))
        server.enqueue(MockResponse().setBody("""{"code":200,"data":{"total":105,"content":[
            {"name":"../说明.txt"},{"name":"合集.png","is_dir":true},{"name":"说明.txt","locked":{}},
            {"name":"封面.png"},{"name":"封面.png"}]}}"""))
        assertEquals(AttachmentPage(listOf("/A/封面.png"), null, false), repo.list("/A", null, 1, null))
        assertEquals(2, server.requestCount)
    }

    @Test fun largeDocumentsPreserveUnicodeAndBoundLayout() {
        val line = "长".repeat(1535) + "\uD83C\uDF19" + "文".repeat(1536)
        val chunks = textSections(line)
        assertEquals(line, chunks.joinToString(""))
        assertFalse(chunks.any { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
        assertTrue(textSections("\r\n".repeat(1024)).all { it.lines().size <= 48 })
    }

    @Test fun permissionStaysAtSiteAndNeverFollowsAttachment() = runBlocking {
        val site = client.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("X-Site-Only", "test").build())
        }.build()
        var requests = 0
        val content = client.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests++
            check(request.url.host == "example.invalid" && request.header("X-Site-Only") == null)
            Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body("说明".toResponseBody()).build()
        }.build()
        val remote = AttachmentRepository(NetworkClient.site(site, server.url("/").toString()), content,
            { null }, { false }, { emptyMap() }, { null })
        repeat(2) {
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{"raw_url":"https://example.invalid/f"}}"""))
            assertEquals("说明", attachmentText(remote.bytes("/A/doc.txt", false, null)))
        }
        assertEquals(2, requests)
        assertEquals(2, server.requestCount)
    }

    @Test fun offlineListReadAndMissingFileNeverContactServer() = runBlocking {
        val video = "/A/片.mp4"
        val path = "/A/片.zh.srt"
        offline = true
        files[path] = Offline(path, "", "片.zh.srt", 12, 0, "A", "")
        assertEquals(AttachmentPage(listOf(path), null, true), repo.list("/A", video, 1, null))
        assertEquals("本地字幕", attachmentText(repo.bytes(path, true, null, video)))
        files.clear()
        assertTrue(runCatching { repo.bytes(path, true, null, video) }.exceptionOrNull() is AttachmentProblem)
        assertTrue(runCatching { repo.bytes(path, false, null, video) }.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test fun rejectShareIdentityAndWrongDirectory() = runBlocking {
        assertTrue(runCatching { repo.list("/", "moon:share-preview", 1, null) }.isFailure)
        assertTrue(runCatching { repo.list("/A", "/B/片.mp4", 1, null) }.isFailure)
        assertTrue(runCatching { repo.list("/A", null, 1, "other") }.isFailure)
        assertTrue(runCatching { repo.bytes("/../说明.txt", false, null) }.isFailure)
        assertTrue(runCatching { repo.bytes("/A/说明.txt", false, "other") }.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test fun remoteFileRequiresFreshPermissionAndSizeCheckBeforeTransfer() = runBlocking {
        for (fields in listOf(""""locked":{}""", """"size":2000000""")) {
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{$fields,"raw_url":"https://example.invalid/f"}}"""))
            assertTrue(runCatching { repo.bytes("/A/x.srt", false, null) }.exceptionOrNull() is AttachmentProblem)
        }
        assertEquals(2, server.requestCount)
    }
}
