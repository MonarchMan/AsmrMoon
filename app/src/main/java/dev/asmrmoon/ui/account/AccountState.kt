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

internal class AccountState(private val app: MoonApp, private val scope: CoroutineScope, private val onLogout: () -> Unit) {
    val username = app.account.username
    val authBusy = MutableStateFlow(true)
    val authMessage = MutableStateFlow<String?>(null)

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
        authMessage.value = null
        scope.launch {
            try {
                if (logout) app.account.logout() else app.account.login(name, password, otp)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val code = when (e) {
                    is SiteError -> e.status
                    is HttpException -> e.code()
                    else -> null
                }
                authMessage.value = when {
                    logout -> "已清除本机登录，未能确认服务器会话已注销"
                    code == 402 -> "请输入两步验证码后重试"
                    code == 429 -> "尝试次数过多，请稍后再试"
                    e is SiteError && !e.detail.isNullOrBlank() -> {
                        val reason = when {
                            e.detail.equals("username or password is incorrect", true) ->
                                "用户名或密码不正确，请使用站点用户名和密码"
                            e.detail.contains("LoginReq.Username") -> "用户名格式不符合站点要求"
                            else -> e.detail.lineSequence().first().take(140)
                        }
                        "$reason（$code）"
                    }
                    code == 403 -> "登录被拒绝，请检查账号权限或设备数量"
                    e is HttpException -> "登录请求失败（HTTP $code）"
                    code != null -> "登录失败，请检查账号、密码及验证码（$code）"
                    else -> "无法完成登录，请检查网络后重试"
                }
            } finally {
                authBusy.value = false
            }
            if (logout) onLogout()
        }
    }
}
