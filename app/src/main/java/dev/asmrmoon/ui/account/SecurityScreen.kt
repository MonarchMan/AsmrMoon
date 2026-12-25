package dev.asmrmoon.ui.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.asmrmoon.data.remote.dto.OtpSetup
import dev.asmrmoon.model.Account
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.*

/** 各敏感操作单独确认，离开页面时不保留密码和验证密钥。 */
private enum class Change(val title: String) {
    Picture("更换头像"), Remove("删除头像"), Identity("修改账号资料"), Otp("开启两步验证")
}

/** 从系统图片选择器读取并预览处理结果，用户确认后才上传。 */
@Composable
internal fun SecurityScreen(shell: Shell) {
    val model = shell.vm.account
    val user by model.username.collectAsStateWithLifecycle()
    val settings by shell.vm.artwork.collectAsStateWithLifecycle()
    val changed by model.profileChanged.collectAsStateWithLifecycle()
    var disconnect by remember { mutableStateOf(false) }
    val name = user ?: return
    val scope = rememberCoroutineScope()
    var profile by remember(name) { mutableStateOf(model.cachedProfile()) }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var change by remember(name) { mutableStateOf<Change?>(null) }
    var image by remember { mutableStateOf<ByteArray?>(null) }
    var setup by remember(name) { mutableStateOf<OtpSetup?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun cancel() { change = null; image = null; setup = null; error = null }
    fun execute(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() } catch (e: Exception) {
                ensureActive()
                error = if (change == Change.Otp) "验证失败，请核对动态码并重试" else describe(e)
            } finally { busy = false }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) execute {
            image = model.prepareAvatar(uri)
            change = Change.Picture
        }
    }
    LaunchedEffect(name, revision, changed) {
        busy = true
        error = null
        try { profile = model.profile(revision > 0) }
        catch (e: Exception) { ensureActive(); error = describe(e) }
        finally { busy = false }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Header("资料与安全", shell::back)
        RefreshArea(busy, { if (!busy) revision++ }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val current = profile
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Avatar(name, current)
                    Column(Modifier.weight(1f)) {
                        NameText(name)
                        current?.email?.takeIf(String::isNotBlank)?.let { Label(it) }
                    }
                }
                if (change == null) error?.let { RetryHint(it) }
                if (current != null) {
                    Group {
                        if (settings?.avatar_enabled != "false") MenuRow(Icons.Rounded.AddPhotoAlternate, "更换头像") { if (!busy) pick.launch("image/*") }
                        if (settings?.avatar_enabled != "false" && (!current.avatar.isNullOrBlank() || !current.avatar_large.isNullOrBlank()))
                            MenuRow(Icons.Rounded.DeleteOutline, "删除头像") { if (!busy) change = Change.Remove }
                        MenuRow(Icons.Rounded.Lock, "用户名与密码") { if (!busy) change = Change.Identity }
                    }
                    Group {
                        if (current.otp) Row(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("两步验证", Modifier.weight(1f)); Label("已开启")
                        } else MenuRow(Icons.Rounded.VerifiedUser, "两步验证", "未开启") {
                            execute { setup = model.generateOtp(); change = Change.Otp }
                        }
                        MenuRow(Icons.Rounded.Devices, "登录设备") { if (!busy) shell.nav.navigate("devices") }
                    }
                    if (settings?.googleEnabled == true) {
                        if (current.sso_id.isNullOrBlank()) GoogleBindingNotice(enabled = !busy)
                        else TextButton({ disconnect = true }, enabled = !busy) { Text("解除 Google 绑定") }
                    }
                }
            }
        }
    }
    if (disconnect) AlertDialog(onDismissRequest = { disconnect = false }, title = { Text("解除 Google 绑定？") },
        text = { Text("请确保仍能使用用户名和密码登录。") },
        confirmButton = { TextButton({ disconnect = false; execute { model.unlink() } }) { Text("解除绑定") } },
        dismissButton = { TextButton({ disconnect = false }) { Text("取消") } })
    change?.let { kind ->
        ChangeDialog(kind, name, image, setup, busy, error, ::cancel) { updated, password, code ->
            execute {
                when (kind) {
                    Change.Picture -> model.changeAvatar(requireNotNull(image))
                    Change.Remove -> model.changeAvatar(null)
                    Change.Identity -> model.update(updated, password)
                    Change.Otp -> model.enableOtp(requireNotNull(setup), code)
                }
                cancel()
                if (kind != Change.Identity) {
                    revision++
                    shell.ui.message("已更新")
                }
            }
        }
    }
}

/** 绑定由网站完成。提示仅在本页展示，不发起授权或跳转到浏览器。 */
@Composable
private fun GoogleBindingNotice(enabled: Boolean) {
    var visible by remember { mutableStateOf(false) }
    OutlinedButton({ visible = true }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = enabled) {
        Text("绑定 Google")
    }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text("绑定 Google 账号") },
        text = { Text("App 暂不支持绑定 Google 账号。请使用当前账号登录 asmrmoon.com 完成绑定。") },
        confirmButton = { TextButton({ visible = false }) { Text("知道了") } },
    )
}

/** 安全弹窗禁止截图，密钥只在本机渲染，不加载外部二维码链接。 */
@Composable
private fun ChangeDialog(kind: Change, original: String, image: ByteArray?, setup: OtpSetup?,
    busy: Boolean, error: String?, close: () -> Unit, submit: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf(original) }
    var code by remember { mutableStateOf("") }
    val first = remember { TextFieldState() }
    val second = remember { TextFieldState() }
    val same = first.text.toString() == second.text.toString()
    val valid = when (kind) {
        Change.Identity -> name.isNotBlank() && same && (name.trim() != original || first.text.isNotBlank())
        Change.Otp -> code.length == 6
        else -> true
    }
    FormDialog(onDismissRequest = { if (!busy) close() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(kind.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (kind) {
                    Change.Picture -> AsyncImage(image, "头像预览", Modifier.align(Alignment.CenterHorizontally).size(160.dp))
                    Change.Remove -> Text("删除站点头像后，其他设备也将同步。")
                    Change.Identity -> {
                        OutlinedTextField(name, { name = it }, label = { Text("用户名") }, singleLine = true, enabled = !busy)
                        OutlinedSecureTextField(first, label = { Text("新密码（可留空）") },
                            textObfuscationMode = TextObfuscationMode.Hidden, enabled = !busy)
                        OutlinedSecureTextField(second, label = { Text("确认新密码") },
                            textObfuscationMode = TextObfuscationMode.Hidden, enabled = !busy)
                        if (!same && second.text.isNotEmpty()) Text("两次输入不一致")
                        Text("保存后需重新登录。密码留空时保留原密码。")
                    }
                    Change.Otp -> {
                        Text("请在验证器中导入密钥，再输入六位动态码。请妥善保管密钥。")
                        setup?.qr?.takeIf { it.startsWith("data:image/png;base64,") && it.length < 200000 }?.let {
                            val data = remember(it) { runCatching { android.util.Base64.decode(it.substringAfter(','), 0) }.getOrNull() }
                            if (data != null) AsyncImage(data, "验证器二维码", Modifier.align(Alignment.CenterHorizontally).size(150.dp))
                        }
                        Text(setup?.secret.orEmpty())
                        OutlinedTextField(code, { code = it.filter { c -> c in '0'..'9' }.take(6) },
                            label = { Text("动态验证码") }, singleLine = true, enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton({ submit(name, first.text.toString(), code) }, enabled = valid && !busy) {
                Text(if (busy) "提交中…" else if (kind == Change.Identity) "保存并退出" else "确认")
            }
        }, dismissButton = { TextButton(close, enabled = !busy) { Text("取消") } })
}
