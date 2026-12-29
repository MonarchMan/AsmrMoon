package dev.asmrmoon.ui.account

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController

/** 系统选择器只接受本应用的密码凭据。隔离验收通过同一个入口替换读写，避免触达真实密码库。 */
internal interface LoginPasswords {
    val canPick: Boolean
    suspend fun pick(): PasswordCredential?
    suspend fun save(username: String, password: String)
}

internal val LocalLoginPasswords = staticCompositionLocalOf<LoginPasswords?> { null }

/** 仅当前登录条目持有窗口与自动填充会话。输入框离开组合时 Compose 会尝试自动提交，必须提前结束未核验会话。 */
@Composable
internal fun rememberLoginPasswords(nav: NavController): LoginPasswords {
    val activity = LocalActivity.current
    val entry = LocalLifecycleOwner.current
    val provider = LocalLoginPasswords.current ?: remember(activity) { SystemPasswords(activity) }
    val autofill = LocalAutofillManager.current
    val session = remember(entry, autofill) {
        LoginSaveSession(commit = { autofill?.commit() }, cancel = { autofill?.cancel() })
    }
    DisposableEffect(nav, entry, session) {
        // 1、只在确实离开本条目时取消。系统选择器遮挡窗口和取消预测返回都不算离开。
        val listener = NavController.OnDestinationChangedListener { controller, _, _ ->
            session.setActive(controller.currentBackStackEntry === entry)
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose {
            nav.removeOnDestinationChangedListener(listener)
            session.setActive(false)
        }
    }
    return remember(provider, session) {
        object : LoginPasswords by provider {
            override suspend fun save(username: String, password: String) {
                if (!canPick) return session.save(null)
                session.save { provider.save(username, password) }
            }
        }
    }
}

/** Android 14 起可直接请求系统密码管理器。旧系统与没有凭据提供方的设备通过 Autofill 保存。 */
private class SystemPasswords(private val activity: Activity?) : LoginPasswords {
    override val canPick = activity != null && Build.VERSION.SDK_INT >= 34
    private val manager by lazy { CredentialManager.create(checkNotNull(activity)) }

    /** 2、只响应用户点选。取消保留现有输入，不发起登录或改写密码。 */
    override suspend fun pick(): PasswordCredential? = try {
        val request = GetCredentialRequest(listOf(GetPasswordOption(isAutoSelectAllowed = false)))
        manager.getCredential(checkNotNull(activity), request).credential as? PasswordCredential
    } catch (_: GetCredentialCancellationException) {
        null
    }

    /** 3、系统选择器自行处理确认，应用不指定网站来源。 */
    override suspend fun save(username: String, password: String) {
        manager.createCredential(checkNotNull(activity), CreatePasswordRequest(
            id = username, password = password, isAutoSelectAllowed = false,
            preferImmediatelyAvailableCredentials = true,
        ))
    }
}

/** 每次进入登录表单只结束一次自动填充。仅在主线程使用，不持有用户名、密码或动态码。 */
internal class LoginSaveSession(private val commit: () -> Unit, private val cancel: () -> Unit) {
    private var active = false
    private var pending: Any? = null

    /** 从注册或找回页面返回时开启新会话。预测返回的预览页没有成为栈顶时，不能取消前台表单。 */
    fun setActive(current: Boolean) {
        if (active == current) return
        active = current
        if (current) pending = Any() else if (pending != null) finish(false)
    }

    /** 4、仅在系统不支持密码保存时提交给 Autofill。主动取消、成功或异常都不能再弹第二个窗口。 */
    suspend fun save(request: (suspend () -> Unit)?) {
        val visit = pending ?: return
        var fallback = request == null
        try {
            request?.invoke()
        } catch (_: CreateCredentialCancellationException) {
            // 用户选择不保存，登录结果仍有效。
        } catch (e: CreateCredentialException) {
            fallback = e is CreateCredentialNoCreateOptionException ||
                e is CreateCredentialProviderConfigurationException || e is CreateCredentialUnsupportedException
            if (!fallback) throw e
        } finally {
            // 等系统返回期间可能已离开，又进入了同一条目。迟到的结果不能提交下一次输入。
            if (pending === visit) finish(fallback)
        }
    }

    private fun finish(submit: Boolean) {
        pending = null
        if (submit) commit() else runCatching { cancel() }
    }
}
