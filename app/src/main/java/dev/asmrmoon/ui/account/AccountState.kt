package dev.asmrmoon.ui.account

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.MemoryCache
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.Listening
import dev.asmrmoon.model.Account
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import retrofit2.HttpException

/** 按失败原因决定提示与输入焦点，不将站点原始响应直接展示给用户。 */
internal data class AuthNotice(val message: String, val needsCode: Boolean = false)

internal fun loginNotice(error: Exception): AuthNotice {
    val code = when (error) {
        is SiteError -> error.status
        is HttpException -> error.code()
        else -> null
    }
    return when {
        code == 402 -> AuthNotice("请填写验证器中的最新动态码", needsCode = true)
        code == 429 -> AuthNotice("登录尝试过于频繁，请稍后再试")
        code == 403 -> AuthNotice("登录被拒绝，请检查账号权限或已登录的设备数量")
        error is SiteError && error.detail.orEmpty().contains("LoginReq.Username") ->
            AuthNotice("用户名格式不正确，请填写站点用户名")
        code == 401 || (error is SiteError && error.detail.equals("username or password is incorrect", true)) ->
            AuthNotice("用户名或密码不正确，请检查后重试")
        code == 400 -> AuthNotice("请检查用户名、密码和两步验证设置")
        code != null -> AuthNotice("站点暂时无法完成登录，请稍后重试（$code）")
        else -> AuthNotice("无法连接 ASMR Moon，请检查网络后重试")
    }
}

internal class AccountState(private val app: MoonApp, private val scope: CoroutineScope, private val onLogout: () -> Unit) {
    val username = app.account.username
    val authBusy = MutableStateFlow(true)
    val authNotice = MutableStateFlow<AuthNotice?>(null)

    private val accounts = MemoryCache<String, Account>(1)
    private val stats = MemoryCache<String, Listening>(1)

    fun cachedProfile() = username.value?.let { accounts.get(it)?.value }
    fun cachedListening() = username.value?.let { stats.get(it)?.value }
    suspend fun profile(force: Boolean = false): Account {
        val name = username.value ?: throw SiteError(401)
        if (!force) accounts.get(name)?.takeIf { it.fresh(15 * MINUTE) }?.let { return it.value }
        return app.account.identify().also { if (username.value == name) accounts.put(name, Timed(it)) }
    }
    suspend fun listening(force: Boolean = false): Listening {
        val name = username.value ?: throw SiteError(401)
        if (!force) stats.get(name)?.takeIf { it.fresh(5 * MINUTE) }?.let { return it.value }
        return app.account.listening().also { if (username.value == name) stats.put(name, Timed(it)) }
    }

    fun clearProfile() {
        accounts.clear()
        stats.clear()
    }

    fun restore() {
        scope.launch {
            try { app.account.restore() }
            finally { authBusy.value = false }
        }
    }

    fun authenticate(name: String, password: String, otp: String) {
        if (authBusy.value) return
        val logout = username.value != null
        authBusy.value = true
        authNotice.value = null
        scope.launch {
            try {
                if (logout) app.account.logout() else app.account.login(name, password, otp)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                authNotice.value = if (logout) AuthNotice("已清除本机登录，未能确认服务器会话已注销")
                    else loginNotice(e)
            } finally {
                authBusy.value = false
            }
            if (logout) onLogout()
        }
    }
}
