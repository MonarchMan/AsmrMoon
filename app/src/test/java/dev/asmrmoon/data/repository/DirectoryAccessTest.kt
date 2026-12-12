package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.remote.DirectoryAccess
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.SearchRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 验证锁定提示、密码传递范围和失效处理，不使用真实用户资料。 */
class DirectoryAccessTest {
    private val server = MockWebServer()
    private val api = DirectoryAccess(NetworkClient.site(OkHttpClient(), server.url("/").toString()))
    private fun reply(data: String = "{}") {
        server.enqueue(MockResponse().setBody("""{"code":200,"data":$data}"""))
    }
    private fun password() = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject["password"].asString
    @After fun finish() = server.shutdown()

    @Test fun directoryOnlyGrantsDescendants() = runBlocking {
        repeat(6) { reply() }
        api.unlock("/a", "sample")
        api.get(FileRequest("/a/file"))
        api.search(SearchRequest("q", 1, parent = "/ab"))
        api.search(SearchRequest("q", 1))
        api.get(FileRequest("/a/../x"))
        api.clear()
        api.get(FileRequest("/a/file"))
        assertEquals(listOf("sample", "sample", "", "", "", ""), List(6) { password() })
    }

    @Test fun invalidPasswordDoesNotGrantAccess() {
        reply("""{"locked":{"reason":"password"}}""")
        assertThrows(PasswordRequired::class.java) { runBlocking { api.unlock("/a", "wrong") } }
        assertFalse(api.protected("/a"))
    }

    @Test fun revokedAccessDropsTheOldPassword() {
        reply()
        runBlocking { api.unlock("/a", "sample") }
        server.enqueue(MockResponse().setBody("""{"code":403,"message":"invalid password"}"""))
        assertThrows(PasswordRequired::class.java) { runBlocking { api.get(FileRequest("/a/file")) } }
        assertFalse(api.protected("/a"))
    }

    @Test fun restrictedRowsKeepLabelsAndUnknownLocks() = runBlocking {
        reply("""{"total":4,"content":[{"name":"a.mp3","size":12,"label_list":[{"name":"声"},null,{"name":"声"}],
            "locked":{"reason":"tier","required_tier":9999}},{"name":"b.mp3","locked":{}},
            {"name":"c.mp4","locked":{"reason":"tier","required_tier":2}},{"name":"../file.mp3"}]}""")
        val rows = MediaRepository(api).browse("/", "", 1).entries
        assertEquals(3, rows.size)
        assertEquals(listOf("声"), rows.first().labels)
        assertEquals(12L, rows.first().bytes)
        assertEquals("需要满级会员", rows.first().restriction?.message())
        assertEquals("暂无访问权限", rows[1].restriction?.message())
        assertEquals("需要 星舰", rows.last().restriction?.message(mapOf(2 to "星舰")))
    }
}
