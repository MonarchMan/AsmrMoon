package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.SessionStore
import dev.asmrmoon.data.remote.NetworkClient
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.DirectoryAccess
import dev.asmrmoon.data.remote.IdentityCheck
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    // 主动登录、注销与修改账号串行执行。后台恢复不占用此锁，站点慢响应不阻塞切换账号。
    private val changes = Mutex()
    private val lock = Any()
    private val googleSession = GoogleFlow()
    private var loaded = false
    private var token: String? = null
    private var generation = 0L
    private var revision = 0L
    private var verifyingLogin = false

    /** 每次登录和退出都切换代次，即使前后令牌值相同。普通轮换保留代次。 */
    private class Session(val generation: Long, val revision: Long, val token: String?)

    private fun readToken(): String? = synchronized(lock) {
        if (!loaded) {
            token = store.read()
            loaded = true
        }
        token
    }

    private fun snapshot() = synchronized(lock) { Session(generation, revision, readToken()) }

    /** 凭据、代次与可见身份在同一个临界区更新。 */
    private fun save(value: String?, device: String? = null, login: Boolean = false) = synchronized(lock) {
        if (login && value != null) store.begin(value, device?.takeIf { it.isNotBlank() }?.encodeUtf8()?.sha256()?.hex())
        else store.write(value)
        token = value
        loaded = true
        revision++
        if (login || value == null) {
            generation++
            verifyingLogin = login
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
                else -> snapshot()
            }
            // 1、请求排队时可能已经换号。只允许在同一会话内改用轮换后的凭据。
            val check = request.tag(IdentityCheck::class.java)
            if (check != null) {
                if (sent == null || sent.generation != check.generation) throw SiteError(409)
                check.revision = sent.revision
            }
            val builder = request.newBuilder().header("Client-Id", store.clientId)
            if (sent?.token != null) builder.header("Authorization", sent.token)
            val response = chain.proceed(builder.build())
            val refreshed = response.header("x-auth-token")
            if (sent?.token != null) {
                // 读取响应体可能等待网络，放到锁外。轮换后的旧请求不再有权更新或清除凭据。
                try {
                    val invalid = response.code == 401 || (response.code == 403 &&
                        response.peekBody(2048).string().contains("session inactive", true))
                    synchronized(lock) {
                        if (sent.revision == revision) when {
                            invalid -> save(null)
                            response.isSuccessful && !refreshed.isNullOrBlank() && sent.token != refreshed -> {
                                save(refreshed)
                                // 2、身份请求自己触发的轮换，后续业务码仍有权判定该凭据失效。
                                check?.revision = revision
                            }
                        }
                    }
                } catch (failure: Exception) {
                    // 未交给 Retrofit 的响应由本层释放，避免异常正文占住网络连接。
                    response.close()
                    throw failure
                }
            }
            response
        }.build(), baseUrl))
    val api: AsmrMoonApi get() = access

    /** 1、只恢复已有凭据。临时故障保留已核验身份，首次离线时才显示待验证。 */
    suspend fun restore(): Unit = withContext(Dispatchers.IO) {
        val session = synchronized(lock) {
            if (verifyingLogin) return@withContext
            snapshot()
        }
        if (session.token == null) return@withContext
        try {
            identify(session)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 1.a、站点意外返回 HTML、空响应或错误 JSON 结构时也要允许下一轮恢复。
            synchronized(lock) {
                if (session.generation == generation && current.value == null) current.value = "已保存的账号"
            }
        }
    }

    suspend fun identify(): Account = withContext(Dispatchers.IO) { identify(snapshot()) }

    /** 2、身份响应只对发起时的会话有效，拒绝迟到的成功、失效及错误响应。 */
    private suspend fun identify(session: Session): Account {
        if (session.token == null) throw SiteError(401)
        val check = IdentityCheck(session.generation, session.revision)
        val response = api.me(check)
        return synchronized(lock) {
            if (session.generation != generation) throw SiteError(409)
            val user = response.data
            val name = user?.username
            // 2.a、只有明确的身份失效才清除匹配凭据。临时业务错误和资料缺字段都不等于退出。
            if (response.code == 401 || (response.code == 403 &&
                    response.message.orEmpty().contains("session inactive", true)) ||
                (response.code == 200 && (name == "guest" || user?.disabled == true))) {
                if (check.revision == revision) save(null)
                throw SiteError(401)
            }
            if (response.code != 200) throw SiteError(response.code)
            if (name.isNullOrBlank()) throw SiteError(502)
            current.value = name
            verifyingLogin = false
            user
        }
    }

    suspend fun login(username: String, password: String, otp: String) = withContext(Dispatchers.IO) {
        changes.withLock {
            val result = api.login(LoginRequest(username.trim(), passwordDigest(password), otp.trim()))
            if (result.code != 200 || result.data == null) throw SiteError(result.code, result.message)
            establish(result.data)
        }
    }

    /** 两种登录都必须核验 /me 后才能更改可见身份。 */
    private suspend fun establish(result: LoginResult): Account {
        val value = result.token?.takeIf { it.isNotBlank() } ?: throw SiteError(401)
        val candidate = synchronized(lock) {
            save(value, result.device_key, login = true)
            snapshot()
        }
        return try {
            identify(candidate)
        } catch (e: Exception) {
            synchronized(lock) { if (generation == candidate.generation) save(null) }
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
    internal suspend fun beginGoogle() = withContext(Dispatchers.IO) {
        if (username.value != null || !api.settings().checked().googleEnabled) throw SiteError(403)
        googleSession.start(api, store.clientId)
    }
    /** 只接受游客发起的登录。授权期间若已有账号登录，不能覆盖其会话。 */
    internal suspend fun finishGoogle(url: String) = withContext(Dispatchers.IO) {
        changes.withLock {
            if (username.value != null) throw SiteError(409)
            val result = googleSession.finish(api, url)
            if (username.value != null) throw SiteError(409)
            establish(result)
        }
    }
    /** 确认后仅允许清空当前用户的第三方绑定。新增绑定由网站完成。 */
    internal suspend fun unlinkGoogle(owner: String) = changes.withLock {
        val user = identify()
        if (owner != user.username || user.sso_id.isNullOrBlank()) throw SiteError(409)
        api.updateProfile(ProfileUpdate(owner, "", "")).accepted()
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        changes.withLock {
            try {
                val response = api.logout()
                if (response.code != 200) throw SiteError(response.code)
            } finally {
                save(null)
            }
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
        changes.withLock {
            val profile = identify()
            api.updateProfile(ProfileUpdate(name.trim(), password, profile.sso_id ?: throw SiteError(409))).accepted()
            save(null)
        }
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
