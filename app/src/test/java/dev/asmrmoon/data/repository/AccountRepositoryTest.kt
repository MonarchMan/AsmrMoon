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
        var value: String? = null
        override fun read() = value
        override fun write(token: String?) { value = token }
    }
    private val client = OkHttpClient()
    private val session = AccountRepository(client, store, server.url("/").toString())
    private fun enqueue(json: String) = server.enqueue(MockResponse().setBody(json))
    private val ok = """{"code":200,"data":{"token":"test-token"}}"""
    private val me = """{"code":200,"data":{"username":"test","disabled":false}}"""

    @After fun shutdown() = server.shutdown()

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
