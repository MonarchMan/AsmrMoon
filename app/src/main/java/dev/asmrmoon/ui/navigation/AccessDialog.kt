package dev.asmrmoon.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*

/** 仅本次点击有效，离开对话框不保存密码。 */
internal class AccessRequest(val item: MediaEntry, val proceed: () -> Unit)

/** 展示站点限制，只有密码限制才向用户索取凭据。 */
@Composable
internal fun AccessDialog(shell: Shell, request: AccessRequest) {
    val lock = request.item.restriction ?: return
    val password = lock.reason == "password"
    val username by shell.vm.account.username.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val secret = remember { TextFieldState() }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var names by remember { mutableStateOf(emptyMap<Int, String>()) }
    LaunchedEffect(lock) {
        if (lock.reason == "tier") try { names = shell.vm.catalog.tierNames() }
        catch (_: Exception) { ensureActive() }
    }
    fun dismiss() { shell.ui.accessRequest = null }
    FormDialog(onDismissRequest = ::dismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        icon = { Icon(Icons.Rounded.Lock, null) }, title = { Text(lock.message(names)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(request.item.name, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (password) {
                    OutlinedSecureTextField(secret, label = { Text("访问密码") },
                        enabled = !busy, textObfuscationMode = TextObfuscationMode.Hidden)
                    Text("只在当前会话中使用", style = MaterialTheme.typography.bodySmall)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }, dismissButton = { TextButton(::dismiss) { Text(if (password) "取消" else "知道了") } },
        confirmButton = {
            if (password) TextButton(enabled = !busy && secret.text.isNotEmpty(), onClick = {
                busy = true
                scope.launch {
                    try {
                        shell.vm.unlock(request.item.path, secret.text.toString())
                        ensureActive()
                        if (shell.ui.accessRequest === request) {
                            dismiss()
                            request.proceed()
                        }
                    } catch (e: Exception) {
                        ensureActive()
                        error = if (e is PasswordRequired) "密码未通过验证，请重新输入" else describe(e)
                    } finally { busy = false }
                }
            }) { Text(if (busy) "正在验证…" else "解锁") }
            else if (lock.reason == "tier") TextButton({
                dismiss()
                shell.ui.detail = null
                shell.ui.libraryPanel = null
                shell.account()
            }) { Text(if (username == null) "登录" else "查看等级") }
        })
}
