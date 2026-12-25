package dev.asmrmoon.data.repository

import com.google.gson.JsonParser
import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.FileRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AccountRepositoryTest {
    private val server = MockWebServer()
    private val store = object : SessionStore {
        override val clientId = "test-client"
        private var device: String? = null
        override fun begin(token: String, deviceDigest: String?) { write(token); device = deviceDigest }
        override fun deviceDigest() = device
        var value: String? = null
        override fun read() = value
        override fun write(token: String?) { value = token }
    }
    private val client = OkHttpClient()
    private val session = AccountRepository(client, store, server.url("/").toString())
    private fun enqueue(json: String) = server.enqueue(MockResponse().setBody(json))
    private val ok = """{"code":200,"data":{"token":"test-token"}}"""
    private val me = """{"code":200,"data":{"username":"test","disabled":false}}"""
    private val publicSettings = """{"code":200,"data":{"allow_register":"true","sso_login_enabled":"true","sso_login_platform":"Google"}}"""
    private val callback = "https://asmrmoon.com/api/auth/sso_callback?method=sso_get_token"

    /** 网页回调必须对应应用主动请求的 state，不能重复登录或被外部链接替换。 */
    @Test fun googleChecksStateHostAndIdentityBeforeAcceptingSession() = runBlocking {
        enqueue(publicSettings)
        val state = "isolated-sample-42"
        val redirect = "https://accounts.google.com/o/oauth2/v2/auth?response_type=code&state=$state&redirect_uri=" +
            java.net.URLEncoder.encode(callback, "UTF-8")
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", redirect))
        assertEquals(redirect, session.beginGoogle())
        val url = "$callback&state=$state&code=example"
        for (bad in listOf(url.replace(state, "unknown"), url.replace("asmrmoon.com", "example.org"),
            "$url&state=$state", url.replace("sso_get_token", "get_sso_id"))) {
            assertThrows(SiteError::class.java) { runBlocking { session.finishGoogle(bad) } }
        }
        assertEquals(2, server.requestCount)
        enqueue("""<script>window.opener.postMessage({"token":"sample","device_key":"this"}, "*")</script>""")
        enqueue(me)
        session.finishGoogle(url)
        assertEquals("test", session.username.value)
        assertThrows(SiteError::class.java) { runBlocking { session.finishGoogle(url) } }
        assertEquals(4, server.requestCount)
    }

    /** 已登录账号不发起 Google 授权，旧绑定回调不得请求接口或修改当前会话。 */
    @Test fun signedInAccountRejectsGoogleBinding() = runBlocking {
        enqueue(ok)
        enqueue(me)
        session.login("test", "example", "")
        val oldLink = callback.replace("sso_get_token", "get_sso_id") + "&state=isolated-sample-42&code=example"
        assertThrows(SiteError::class.java) { runBlocking { session.beginGoogle() } }
        assertThrows(SiteError::class.java) { runBlocking { session.finishGoogle(oldLink) } }
        assertEquals(2, server.requestCount)
        assertEquals("test", session.username.value)
        assertEquals("test-token", store.value)
    }

    /** 邮件验证码保留前导零。找回请求省略用户名，且两个流程均不发送站点令牌。 */
    @Test fun emailActionsUseDistinctPurposeAndPayload() = runBlocking {
        for (reset in listOf(false, true)) {
            enqueue(publicSettings)
            enqueue("""{"code":200}""")
            session.sendCode("sample@example.invalid", reset)
            server.takeRequest()
            val send = server.takeRequest()
            assertEquals(if (reset) "reset" else "register", JsonParser.parseString(send.body.readUtf8()).asJsonObject["purpose"].asString)
            enqueue(publicSettings)
            enqueue("""{"code":200}""")
            session.submitEmail("sample@example.invalid", "012345", "sample", if (reset) null else "sample")
            server.takeRequest()
            val submit = server.takeRequest()
            assertEquals(if (reset) "/api/auth/reset_pwd" else "/api/auth/register", submit.path)
            assertNull(submit.getHeader("Authorization"))
            val body = JsonParser.parseString(submit.body.readUtf8()).asJsonObject
            assertEquals(!reset, body.has("username"))
            assertEquals("012345", body["code"].asString)
        }
    }

    @After fun shutdown() = server.shutdown()

    /** 不允许从设备列表退出本机，也不能把已失效的行当作可操作设备。 */
    @Test fun deviceOperationsRecheckCurrentSession() = runBlocking {
        enqueue("""{"code":200,"data":{"token":"fixture","device_key":"this"}}""")
        enqueue(me)
        session.login("test", "test", "")
        val devices = """{"code":200,"data":[{"session_id":"other","status":0},{"session_id":"this","status":0}]}"""
        enqueue(devices)
        val rows = session.devices()
        assertTrue(rows.first().here)
        assertFalse(rows.first().canEvict)
        assertThrows(SiteError::class.java) { runBlocking { session.evict(rows.first()) } }
        enqueue(devices)
        enqueue("""{"code":200}""")
        session.evict(rows.last())
        repeat(4) { server.takeRequest() }
        val call = server.takeRequest()
        assertEquals("/api/me/sessions/evict", call.path)
        assertEquals("other", JsonParser.parseString(call.body.readUtf8()).asJsonObject["session_id"].asString)
    }

    @Test fun oldLoginSupportsReadOnlyDeviceList() = runBlocking {
        store.value = "fixture"
        enqueue(me)
        session.restore()
        enqueue("""{"code":200,"data":[{"session_id":"old","status":0}]}""")
        assertFalse(session.devices().single().canEvict)
        assertEquals("test", session.username.value)
    }

    @Test fun updatePreservesLinkAndOnlyEndsSessionOnSuccess() = runBlocking {
        val account = """{"code":200,"data":{"username":"test","sso_id":"binding"}}"""
        enqueue(ok)
        enqueue(account)
        session.login("test", "test", "")
        enqueue(account)
        enqueue("""{"code":403}""")
        assertThrows(SiteError::class.java) { runBlocking { session.update("new", "") } }
        assertEquals("test", session.username.value)
        enqueue(account)
        enqueue("""{"code":200}""")
        session.update("new", "")
        repeat(5) { server.takeRequest() }
        val call = server.takeRequest()
        assertEquals("/api/me/update", call.path)
        assertEquals("binding", JsonParser.parseString(call.body.readUtf8()).asJsonObject["sso_id"].asString)
        assertNull(session.username.value)
    }

    @Test fun loginUsesWebDigestOtpAndRawTokenThenRotatesAndLogsOut() = runBlocking {
        enqueue(ok)
        server.enqueue(MockResponse().setBody(me).setHeader("x-auth-token", "rotated"))
        session.login(" test ", "示例Pass!", "012345")
        val login = server.takeRequest()
        assertEquals("/api/auth/login/hash", login.path)
        assertEquals("POST", login.method)
        assertEquals("test-client", login.getHeader("Client-Id"))
        assertNull(login.getHeader("Authorization"))
        val body = JsonParser.parseString(login.body.readUtf8()).asJsonObject
        assertEquals("test", body["username"].asString)
        assertEquals("4e46d06bd83385f9160d884b020d1dfa137cdd88ddd1e28924d2a63d7fd87016", body["password"].asString)
        assertEquals("012345", body["otp_code"].asString)
        val profile = server.takeRequest()
        assertEquals("/api/me", profile.path)
        assertEquals("test-token", profile.getHeader("Authorization"))
        assertEquals("test", session.username.value)
        assertEquals("rotated", store.value)
        enqueue("""{"code":200,"data":null}""")
        session.logout()
        val logout = server.takeRequest()
        assertEquals("/api/auth/logout", logout.path)
        assertEquals("GET", logout.method)
        assertEquals("rotated", logout.getHeader("Authorization"))
        assertNull(store.value)
        assertNull(session.username.value)
    }

    @Test fun loginKeepsBusinessErrorSeparateFromHttpStatus() {
        enqueue("""{"code":400,"message":"username or password is incorrect","data":null}""")
        val error = assertThrows(SiteError::class.java) { runBlocking { session.login("test", "pw", "") } }
        assertEquals(400, error.status)
        assertEquals("username or password is incorrect", error.detail)
        assertNull(store.value)
    }

    @Test fun otpChallengeDoesNotSaveToken() {
        enqueue("""{"code":402,"data":null}""")
        assertEquals(402, assertThrows(SiteError::class.java) {
            runBlocking { session.login("test", "pw", "") }
        }.status)
        assertNull(store.value)
    }

    @Test fun guestFallbackIsNotLoginSuccess() {
        enqueue(ok)
        enqueue("""{"code":200,"data":{"username":"guest"}}""")
        assertThrows(SiteError::class.java) { runBlocking { session.login("test", "pw", "") } }
        assertNull(store.value)
    }

    @Test fun restoredIdentityOnlyAuthenticatesApiNotMediaClient() = runBlocking {
        store.value = "persisted"
        enqueue(me)
        session.restore()
        assertEquals("test", session.username.value)
        server.takeRequest()
        enqueue("""{"code":403,"data":null}""")
        session.api.get(FileRequest("/private"))
        assertEquals("persisted", server.takeRequest().getHeader("Authorization"))
        assertEquals("persisted", store.value)
        enqueue(me)
        NetworkClient.site(client, server.url("/").toString()).me()
        assertNull(server.takeRequest().getHeader("Authorization"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("session inactive"))
        assertThrows(retrofit2.HttpException::class.java) { runBlocking { session.api.me() } }
        assertNull(store.value)
    }

    @Test fun failedLogoutStillClearsLocalToken() {
        store.value = "persisted"
        server.enqueue(MockResponse().setResponseCode(503))
        assertThrows(retrofit2.HttpException::class.java) { runBlocking { session.logout() } }
        assertNull(store.value)
    }
}
