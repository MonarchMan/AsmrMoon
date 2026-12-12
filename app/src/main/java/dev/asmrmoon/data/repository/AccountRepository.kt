package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.DirectoryAccess
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.LoginRequest
import dev.asmrmoon.data.remote.dto.SendCode
import dev.asmrmoon.data.remote.dto.EmailAction
import dev.asmrmoon.data.remote.dto.LoginResult
import dev.asmrmoon.data.remote.dto.Eviction
import dev.asmrmoon.data.remote.dto.ProfileUpdate
import dev.asmrmoon.data.remote.dto.OtpVerification
import dev.asmrmoon.data.remote.dto.OtpSetup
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
    private val googleSession = GoogleFlow()
    private var loaded = false
    private var token: String? = null

    private fun readToken(): String? = synchronized(lock) {
        if (!loaded) {
            token = store.read()
            loaded = true
        }
        token
    }

    private fun save(value: String?, device: String? = null, login: Boolean = false) = synchronized(lock) {
        if (login && value != null) store.begin(value, device?.takeIf { it.isNotBlank() }?.encodeUtf8()?.sha256()?.hex())
        else store.write(value)
        token = value
        loaded = true
        if (value == null) {
            access.clear()
            googleSession.cancel()
            current.value = null
        }
    }

    internal val access: DirectoryAccess = DirectoryAccess(NetworkClient.site(client.newBuilder()
        .followRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val sent = when (request.url.encodedPath) {
                "/api/auth/login/hash", "/api/auth/send_code", "/api/auth/register", "/api/auth/reset_pwd",
                "/api/auth/sso", "/api/auth/sso_callback" -> null
                else -> readToken()
            }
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
        }.build(), baseUrl))
    val api: AsmrMoonApi get() = access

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

    suspend fun identify(): Account = withContext(Dispatchers.IO) {
        val response = api.me()
        val user = response.data
        val name = user?.username
        if (response.code != 200 || name.isNullOrBlank() || name == "guest" || user.disabled) {
            save(null)
            throw SiteError(if (response.code == 200) 401 else response.code, "登录后未能确认账号身份")
        }
        current.value = name
        user
    }

    suspend fun login(username: String, password: String, otp: String) = withContext(Dispatchers.IO) {
        val result = api.login(LoginRequest(username.trim(), passwordDigest(password), otp.trim()))
        if (result.code != 200 || result.data == null) throw SiteError(result.code, result.message)
        establish(result.data)
    }

    /** 两种登录都必须核验 /me 后才能更改可见身份。 */
    private suspend fun establish(result: LoginResult): Account {
        val value = result.token?.takeIf { it.isNotBlank() } ?: throw SiteError(401)
        googleSession.cancel()
        access.clear()
        save(value, result.device_key, login = true)
        return try {
            identify()
        } catch (e: Exception) {
            save(null)
            throw e
        }
    }

    /** 注册和找回不继承现有登录。站点在提交前仍可关闭入口。 */
    internal suspend fun sendCode(email: String, reset: Boolean) {
        if (username.value != null || api.settings().checked().allow_register != "true") throw SiteError(403)
        api.sendCode(SendCode(email.trim(), if (reset) "reset" else "register")).accepted()
    }
    internal suspend fun submitEmail(email: String, code: String, password: String, name: String?) {
        require(password.isNotEmpty() && code.isNotBlank() && name?.isBlank() != true)
        if (username.value != null || api.settings().checked().allow_register != "true") throw SiteError(403)
        val body = EmailAction(email.trim(), code.trim(), password, name?.trim())
        if (name == null) api.resetPassword(body).accepted() else api.register(body).accepted()
    }

    /** 只把经过校验的 Google 授权页交给浏览器，不向浏览器传递本站会话。 */
    internal suspend fun beginGoogle(link: Boolean) = withContext(Dispatchers.IO) {
        if (link != (username.value != null) || !api.settings().checked().googleEnabled) throw SiteError(403)
        googleSession.start(api, store.clientId, username.value)
    }
    internal suspend fun finishGoogle(url: String) = withContext(Dispatchers.IO) {
        val owner = username.value
        val result = googleSession.finish(api, url, owner)
        if (username.value != owner) throw SiteError(409)
        if (owner == null) establish(result) else changeBinding(requireNotNull(result.sso_id), owner)
    }
    internal suspend fun changeBinding(id: String, owner: String) {
        val user = identify()
        if (owner != user.username || (id.isNotEmpty() && !user.sso_id.isNullOrEmpty())) throw SiteError(409)
        api.updateProfile(ProfileUpdate(owner, "", id)).accepted()
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            val response = api.logout()
            if (response.code != 200) throw SiteError(response.code)
        } finally {
            save(null)
        }
    }

    /** 站点写操作允许返回空 data。HTTP 成功仍须检查业务码。 */
    private fun dev.asmrmoon.data.remote.ResponseBody<*>.accepted() {
        if (code != 200) throw SiteError(code)
    }

    /** 登录设备仅在内存保留操作所需标识。旧版登录找不到本机时只允许查看。 */
    internal suspend fun devices() = withContext(Dispatchers.IO) {
        val digest = store.deviceDigest()
        val rows = api.sessions().checked().filter { !it.session_id.isNullOrBlank() }
        val current = rows.firstOrNull { it.session_id?.encodeUtf8()?.sha256()?.hex() == digest }
        rows.map { row ->
            Device(row.session_id!!, row.ua.orEmpty(), row.last_active, row.status == 0,
                row === current, current != null && row !== current && row.status == 0)
        }.sortedByDescending { it.here }
    }

    /** 再次匹配设备状态，避免过期界面操作本机或已离线设备。 */
    internal suspend fun evict(device: Device) {
        if (!device.canEvict || devices().none { it.id == device.id && it.canEvict }) throw SiteError(409)
        api.evict(Eviction(device.id)).accepted()
    }

    /** 用户确认后修改资料。保留已有绑定，资料变更成功后要求重新验证身份。 */
    internal suspend fun update(name: String, password: String) = withContext(Dispatchers.IO) {
        require(name.isNotBlank())
        val profile = identify()
        api.updateProfile(ProfileUpdate(name.trim(), password, profile.sso_id ?: throw SiteError(409))).accepted()
        save(null)
    }

    /** 生成的密钥仅供当前页面验证。 */
    internal suspend fun otp(): OtpSetup = api.generateOtp().checked().also {
        if (it.secret.isNullOrBlank()) throw SiteError(502)
    }
    internal suspend fun enableOtp(setup: OtpSetup, code: String) {
        require(code.matches(Regex("[0-9]{6}")))
        api.verifyOtp(OtpVerification(code, requireNotNull(setup.secret))).accepted()
    }
    internal suspend fun avatar(image: ByteArray?) {
        if (image == null) api.removeAvatar().accepted()
        else api.uploadAvatar(image.asJpeg()).accepted()
    }
}

/** 不保留 IP，操作标识仅传回同一站点。 */
internal class Device(internal val id: String, val agent: String, val lastActive: Long?,
    val active: Boolean, val here: Boolean, val canEvict: Boolean)
