package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.PublicShareApi
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.domain.resourceFromLink
import dev.asmrmoon.domain.shareLink
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.share.ShareState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** 只使用模拟端点，运行测试不会访问真实分享或消耗其次数。 */
class PublicShareTest {
    private val server = MockWebServer()
    private val api = PublicShareApi.create(OkHttpClient(), server.url("/").toString())
    private val root = "https://asmrmoon.com/s/sample"
    private val repo = PublicShareRepository(api, requireNotNull(shareLink(root)))
    private val public = """{"share_id":"sample","allow_preview":true,"has_password":false,"authed":true}"""

    private fun reply(body: String) {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":$body}"""))
    }
    @After fun close() = server.shutdown()

    @Test fun onlyOfficialPagesCanStartAShare() {
        assertEquals("/", shareLink("$root/")?.path)
        assertEquals("/文件/one + two.mp3", shareLink("$root/文件/one%20+%20two.mp3?extra=ignored")?.path)
        assertEquals("sample", shareLink(root)?.id)
        listOf("http://asmrmoon.com/s/sample", "https://x@asmrmoon.com/s/sample",
            "https://asmrmoon.com.invalid/s/sample", "https://asmrmoon.com/s/", "$root/%2E./file",
            "$root/one%2Ftwo", "$root/one%5Ctwo", "$root//nested", "$root/%00").forEach { assertNull(shareLink(it)) }
        listOf("s", "sd", "sp").forEach { assertNull(resourceFromLink("https://asmrmoon.com/$it/sample/a.mp4")) }
    }

    @Test fun noNetworkUntilConfirmedAndNoFallbackToDownloads() = runBlocking {
        ShareState(repo, this, MutableStateFlow(null)).close()
        assertEquals(0, server.requestCount)
        for (response in listOf(public.replace("true", "false"),
            public.dropLast(1) + ""","access_limit":1,"remaining_accesses":0}""")) {
            reply(response)
            repo.inspect()
            assertEquals(403, (runCatching { repo.open() }.exceptionOrNull() as SiteError).status)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun protectedLinksUseAnonymousRequestsAndRestrictedPaths() = runBlocking {
        reply("""{"share_id":"sample","allow_preview":true,"has_password":true,"authed":false}""")
        repo.inspect()
        assertEquals(401, (runCatching { repo.open() }.exceptionOrNull() as SiteError).status)
        reply("""{"token":"mock"}""")
        repo.unlock("example")
        reply("""{"item":{"name":"合集","path":"/","is_dir":true}}""")
        assertEquals(MediaType.FOLDER, repo.open().kind)
        reply("""{"has_more":true,"content":[{"name":"test.mp3","path":"/test.mp3","is_dir":false},
            {"name":"a","path":"/other/a","is_dir":true},{"name":"..","path":"/..","is_dir":true}]}""")
        val page = repo.page("/", 1)
        assertEquals(2, page.next)
        val track = page.rows.single()
        assertEquals(MediaType.AUDIO, track.kind)
        reply("""{"item":{"name":"test.mp3","path":"/test.mp3","is_dir":false,
            "preview_url":"/sp/sample/test.mp3?auth=mock&type=preview"}}""")
        assertEquals(track.kind, repo.preview(track).kind)
        repo.clear()
        assertEquals(403, (runCatching { repo.preview(track) }.exceptionOrNull() as SiteError).status)
        assertEquals(5, server.requestCount)
        assertEquals("/api/public/share/info?share_id=sample", server.takeRequest().path)
        listOf("auth", "get", "list", "get").forEach { route ->
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/public/share/$route", request.path)
            assertNull(request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            val json = JsonParser.parseString(request.body.readUtf8()).asJsonObject
            assertEquals("sample", json["share_id"].asString)
            assertEquals(route == "auth", json.has("password"))
            assertEquals(route != "auth", json.has("token"))
        }
    }

    @Test fun singleFilePreviewRequiresExactItemPermissionAndAddress() = runBlocking {
        reply(public)
        repo.inspect()
        val item = """{"name":"video.mp4","path":"/","is_dir":false}"""
        reply("""{"item":$item}""")
        val row = repo.open()
        for (url in listOf("/sd/sample", "/sp/other?type=preview", "/sp/sample/a?type=preview",
            "https://example.com/sp/sample?type=preview", "/sp/sample?type=preview&auth=unknown")) {
            reply("""{"item":${item.dropLast(1)},"preview_url":"$url"}}""")
            assertTrue(runCatching { repo.preview(row) }.exceptionOrNull() is IOException)
        }
        reply("""{"item":${item.dropLast(1)},"preview_url":"/sd/sample?type=preview"}}""")
        assertEquals(MediaType.VIDEO, repo.preview(row).kind)
    }

    /** 页面测试保持所有响应可控，确保返回操作不会隐式重发预览请求。 */
    @Test fun navigatingAndBackingOutRequiresExplicitPlayback() = runBlocking {
        val playback = MutableStateFlow<SharedPreview?>(null)
        val state = ShareState(repo, this, playback)
        suspend fun finish() {
            withTimeout(3000L) { while (state.busy) delay(5) }
            assertNull(state.error)
        }
        reply(public)
        reply("""{"item":{"name":"分享","path":"/","is_dir":true}}""")
        reply("""{"content":[{"name":"folder","path":"/folder","is_dir":true}]}""")
        state.inspect()
        finish()
        val rootDir = requireNotNull(state.directory)
        val item = """{"name":"one.mp3","path":"/folder/one.mp3","is_dir":false}"""
        reply("""{"content":[$item]}""")
        state.select(rootDir.page.rows.single())
        finish()
        val child = requireNotNull(state.directory)
        state.select(child.page.rows.single())
        finish()
        assertNull(playback.value)
        assertEquals(4, server.requestCount)
        reply("""{"item":${item.dropLast(1)},"preview_url":"/sp/sample/folder/one.mp3?type=preview"}}""")
        state.play()
        finish()
        assertEquals(MediaType.AUDIO, playback.value?.kind)
        state.back()
        assertNull(playback.value)
        state.back()
        assertSame(child, state.directory)
        state.back()
        assertSame(rootDir, state.directory)
        state.close()
        assertEquals(5, server.requestCount)
    }

    @Test fun shareApiDoesNotFollowRedirects() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/other"))
        reply(public)
        assertTrue(runCatching { repo.inspect() }.isFailure)
        assertEquals(1, server.requestCount)
    }
}
