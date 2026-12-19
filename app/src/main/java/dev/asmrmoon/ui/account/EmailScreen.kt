package dev.asmrmoon.ui.account

import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.*

/** 邮箱验证码与登录 OTP 独立。成功后返回原登录页，不保存或自动回填新密码。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmailScreen(shell: Shell, reset: Boolean) {
    val account = shell.vm.account
    val scope = rememberCoroutineScope()
    SecureForm()
    var email by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val password = remember { TextFieldState() }
    val repeat = remember { TextFieldState() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(0) }
    val title = if (reset) "重置密码" else "注册账号"
    val address = android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val same = password.text.toString() == repeat.text.toString()
    LaunchedEffect(cooldown) { if (cooldown > 0) { delay(1000); cooldown-- } }
    fun submit(send: Boolean) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (send) {
                    account.sendCode(email, reset)
                    cooldown = 60
                    shell.ui.message("验证码已发送，请查收邮件")
                } else {
                    account.submitEmail(email, code, password.text.toString(), username.takeUnless { reset })
                    shell.back()
                    shell.ui.message(if (reset) "密码已重置，请重新登录" else "注册成功，请登录")
                }
            } catch (e: Exception) {
                ensureActive()
                error = when ((e as? SiteError)?.status) {
                    400 -> "请检查邮箱、验证码和填写的信息"
                    403 -> "站点暂不允许此操作"
                    else -> describe(e)
                }
            } finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        // 横屏键盘弹起后可能只剩一行输入空间，收起键盘即可恢复顶栏。
        if (!isShortLandscape() || !WindowInsets.isImeVisible) Header(title, shell::back)
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!reset) OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("用户名") },
                singleLine = true, enabled = !busy)
            OutlinedTextField(email, { email = it; code = "" }, Modifier.fillMaxWidth(), label = { Text("电子邮箱") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, enabled = !busy)
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("邮箱验证码") },
                singleLine = true, enabled = !busy, trailingIcon = {
                    TextButton({ submit(true) }, enabled = !busy && address && cooldown == 0) {
                        Text(if (cooldown == 0) "发送验证码" else "${cooldown} 秒")
                    }
                })
            OutlinedSecureTextField(password, Modifier.fillMaxWidth(), textObfuscationMode = TextObfuscationMode.Hidden,
                label = { Text(if (reset) "新密码" else "设置密码") }, enabled = !busy)
            OutlinedSecureTextField(repeat, Modifier.fillMaxWidth(), textObfuscationMode = TextObfuscationMode.Hidden,
                label = { Text("确认密码") }, enabled = !busy)
            if (!same && repeat.text.isNotEmpty()) Text("两次密码不一致", color = MaterialTheme.colorScheme.error)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({ submit(false) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !busy && address && (reset || username.isNotBlank()) && code.isNotBlank() && password.text.isNotBlank() && same) {
                Text(if (busy) "提交中…" else if (reset) "确认重置" else "完成注册")
            }
        }
    }
}

/** 站点回调使用 HTTPS。未关联域名时引导用户自行选择，不能将授权结果留给普通网页。 */
@Composable
internal fun GoogleButton(shell: Shell, link: Boolean, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    fun start() {
        busy = true
        scope.launch {
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    val allowed = withContext(Dispatchers.IO) {
                        val state = context.getSystemService(DomainVerificationManager::class.java)
                            ?.getDomainVerificationUserState(context.packageName)
                        state?.isLinkHandlingAllowed == true && (state.hostToStateMap["asmrmoon.com"] ?: 0) != 0
                    }
                    if (!allowed) { settings = true; return@launch }
                }
                val uri = shell.vm.account.google(link)
                context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (e: Exception) { ensureActive(); shell.ui.message("无法启动 Google 授权，请检查站点与浏览器") }
            finally { busy = false }
        }
    }
    OutlinedButton({ if (link) confirm = true else start() }, Modifier.fillMaxWidth().heightIn(min = 50.dp),
        enabled = enabled && !busy) { Text(if (busy) "正在准备…" else if (link) "绑定 Google" else "使用 Google 登录") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("绑定 Google 账号？") },
        text = { Text("请在系统浏览器中选择本人账号，授权完成后将与当前站点账号绑定。") },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } },
        confirmButton = { TextButton({ confirm = false; start() }) { Text("继续") } })
    if (settings) FormDialog(onDismissRequest = { settings = false }, title = { Text("允许从浏览器返回") },
        text = { Text("Google 授权后会返回 asmrmoon.com。请在「默认打开」中允许打开支持的链接，添加该域名，再回来重试。") },
        confirmButton = { TextButton({
            settings = false
            if (Build.VERSION.SDK_INT >= 31) runCatching {
                context.startActivity(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, "package:${context.packageName}".toUri()))
            }.onFailure { shell.ui.message("请在应用信息中设置默认打开方式") }
        }) { Text("打开设置") } },
        dismissButton = { TextButton({ settings = false }) { Text("取消") } })
}
