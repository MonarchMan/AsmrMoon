package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.LoginRequest
import dev.asmrmoon.model.Account
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8

fun passwordDigest(password: String): String =
    "$password-https://github.com/alist-org/alist".encodeUtf8().sha256().hex()

class AccountRepository(
    client: OkHttpClient,
    private val store: SessionStore,
    baseUrl: String = "https://asmrmoon.com/",
) {
    suspend fun listening() = api.listening().checked()

    private val current = MutableStateFlow<String?>(null)
    val username = current.asStateFlow()
    private val lock = Any()
    private var loaded = false
    private var token: String? = null

    private fun readToken(): String? = synchronized(lock) {
        if (!loaded) {
            token = store.read()
            loaded = true
        }
        token
    }

    private fun save(value: String?) = synchronized(lock) {
        store.write(value)
        token = value
        loaded = true
        if (value == null) current.value = null
    }

    val api = NetworkClient.site(client.newBuilder()
        .followRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val sent = if (request.url.encodedPath == "/api/auth/login/hash") null else readToken()
            val builder = request.newBuilder().header("Client-Id", store.clientId)
            if (sent != null) builder.header("Authorization", sent)
            val response = chain.proceed(builder.build())
            val refreshed = response.header("x-auth-token")
            if (sent != null) synchronized(lock) {
                if (sent == token) {
                    when {
                        response.code == 401 || (response.code == 403 &&
                            response.peekBody(2048).string().contains("session inactive", true)) -> save(null)
                        response.isSuccessful && !refreshed.isNullOrBlank() && sent != refreshed -> save(refreshed)
                    }
                }
            }
            response
        }.build(), baseUrl)

    suspend fun restore() = withContext(Dispatchers.IO) {
        if (readToken() != null) {
            try {
                identify()
            } catch (e: IOException) {
                if (readToken() != null) current.value = "已保存的账号"
            } catch (e: retrofit2.HttpException) {
                if (readToken() != null) current.value = "已保存的账号"
            }
        }
    }

    suspend fun identify(): Account {
        val response = api.me()
        val user = response.data
        val name = user?.username
        if (response.code != 200 || name.isNullOrBlank() || name == "guest" || user.disabled) {
            save(null)
            throw SiteError(if (response.code == 200) 401 else response.code, "登录后未能确认账号身份")
        }
        current.value = name
        return user
    }

    suspend fun login(username: String, password: String, otp: String) = withContext(Dispatchers.IO) {
        val result = api.login(LoginRequest(username.trim(), passwordDigest(password), otp.trim()))
        val value = result.data?.token
        if (result.code != 200 || value.isNullOrBlank()) throw SiteError(result.code, result.message)
        save(value)
        try {
            identify()
        } catch (e: Exception) {
            save(null)
            throw e
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            val response = api.logout()
            if (response.code != 200) throw SiteError(response.code)
        } finally {
            save(null)
        }
    }
}
