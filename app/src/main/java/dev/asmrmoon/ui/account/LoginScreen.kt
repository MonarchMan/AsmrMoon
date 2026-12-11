package dev.asmrmoon.ui.account

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun LoginScreen(shell: Shell, site: Boolean) {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val busy by vm.account.authBusy.collectAsStateWithLifecycle()
    val error by vm.account.authMessage.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val restore = window != null && window.attributes.flags and FLAG_SECURE == 0
        if (restore) window.addFlags(FLAG_SECURE)
        onDispose { if (restore) window.clearFlags(FLAG_SECURE) }
    }
    var name by remember { mutableStateOf("") }
    val password = remember { TextFieldState() }
    var reveal by remember { mutableStateOf(false) }
    var otp by remember { mutableStateOf("") }
    val valid = name.isNotBlank() && password.text.isNotEmpty() && !busy
    fun submit() {
        if (!valid) return
        focus.clearFocus()
        reveal = false
        vm.account.authenticate(name, password.text.toString(), otp)
        otp = ""
    }
    LaunchedEffect(user, busy) {
        if (user != null && !busy && shell.nav.currentDestination?.route == "login/{target}") {
            password.clearText()
            shell.back()
            if (site) shell.nav.navigate("library/site") { launchSingleTop = true }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Header("登录 ASMR Moon", shell::back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("用户名") },
                singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
            OutlinedSecureTextField(password, Modifier.fillMaxWidth(), label = { Text("密码") },
                enabled = !busy,
                textObfuscationMode = if (reveal) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                trailingIcon = { TextButton({ reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next))
            OutlinedTextField(otp, { otp = it }, Modifier.fillMaxWidth(), label = { Text("两步验证码（如已开启）") },
                singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }))
            Label("本机加密保存登录令牌，不保存密码。", lines = 2)
            error?.let { Text(it, color = colors.error) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(::submit, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = valid) { Text("登录") }
        }
    }
}
