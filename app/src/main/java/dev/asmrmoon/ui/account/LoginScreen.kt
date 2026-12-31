package dev.asmrmoon.ui.account

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import dev.asmrmoon.ui.components.BackChevron
import dev.asmrmoon.ui.components.HeaderInset
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import dev.asmrmoon.R
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.MoonIconLabel
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.library.SITE_AFTER_LOGIN
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 游客入口和登录表单共用桌面图层，裁去 72 单位画布四周的留量，只显示中心 48 单位。 */
@Composable
internal fun AccountMark(modifier: Modifier) {
    Image(painterResource(R.drawable.ic_moon_foreground), null,
        modifier.clip(RoundedCornerShape(23)).scale(1.5f)
            .paint(painterResource(R.drawable.ic_moon_background), sizeToIntrinsics = false))
}

/** 转场期间登录和邮箱页会短暂共存，最后一个敏感页面退出时才恢复原窗口标志。 */
private val protectedWindows = java.util.WeakHashMap<android.view.Window, Int>()

@Composable
internal fun SecureForm() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val owners = protectedWindows[window] ?: if (window.attributes.flags and FLAG_SECURE == 0) 0 else 1
        protectedWindows[window] = owners + 1
        if (owners == 0) window.addFlags(FLAG_SECURE)
        onDispose {
            val count = (protectedWindows[window] ?: 1) - 1
            if (count == 0) {
                protectedWindows.remove(window)
                window.clearFlags(FLAG_SECURE)
            } else protectedWindows[window] = count
        }
    }
}

/** 横竖屏共用登录标识，站点收藏登录额外标注返回目标。 */
@Composable
private fun LoginIntro(site: Boolean) {
    AccountMark(Modifier.size(72.dp))
    Spacer(Modifier.height(18.dp))
    Text("登录 ASMR Moon", fontWeight = FontWeight.Bold, fontSize = 26.sp,
        lineHeight = 34.sp, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(6.dp))
    Text(if (site) "登录后继续查看站点收藏" else "查看站点收藏、听音时长和社区消息",
        color = colors.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center)
}

/** 矮横屏左右分栏，表单始终位于相同的组合位置，旋转或切换键盘不销毁输入框。 */
@Composable
private fun LoginLayout(site: Boolean, typing: Boolean, back: () -> Unit, form: @Composable (Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bodyWidth = maxWidth - 24.dp
        val split = isShortLandscape() && bodyWidth >= 576.dp
        val formWidth = if (split) minOf(440.dp, bodyWidth * .60f) else 440.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            if (split) Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.align(Alignment.Start).padding(start = HeaderInset)) { BackChevron(back) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    LoginIntro(site)
                }
            }
            Column(Modifier.then(if (split) Modifier.width(formWidth + 12.dp) else Modifier).fillMaxSize()) {
                if (!split && !typing) Box(Modifier.fillMaxWidth().padding(start = HeaderInset).heightIn(min = 52.dp),
                    contentAlignment = Alignment.CenterStart) {
                    BackChevron(back)
                }
                Box(Modifier.align(Alignment.CenterHorizontally).padding(start = if (split) 0.dp else 12.dp, end = 12.dp)
                    .widthIn(max = formWidth)) { form(split) }
            }
        }
    }
}

/** 只有身份核验通过后才离开登录页。密码与动态码只在本次页面内存活。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoginScreen(shell: Shell, site: Boolean) {
    val vm = shell.vm
    val settings by vm.artwork.collectAsStateWithLifecycle()
    val settingsLoading by vm.settingsLoading.collectAsStateWithLifecycle()
    val settingsFailed by vm.settingsFailed.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.fetchArtwork() }
    val user by vm.account.username.collectAsStateWithLifecycle()
    val authenticating by vm.account.authBusy.collectAsStateWithLifecycle()
    val error by vm.account.authNotice.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    SecureForm()
    val login = LocalLifecycleOwner.current
    val passwords = rememberLoginPasswords(shell.nav)
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<PasswordCredential?>(null) }
    var verified by remember { mutableStateOf<String?>(null) }
    val busy = authenticating || picking || user != null
    var name by rememberSaveable { mutableStateOf("") }
    val password = remember { TextFieldState() }
    var reveal by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { reveal = false }
    }
    var otp by remember { mutableStateOf("") }
    var twoStep by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val submitArea = remember { BringIntoViewRequester() }
    var lastFieldFocused by remember { mutableStateOf(false) }
    val typing = isShortLandscape() && WindowInsets.isImeVisible
    // 横屏键盘可能只留一行输入高度，优先跟随焦点，不把正在编辑的密码或动态码推到屏外。
    LaunchedEffect(lastFieldFocused, scroll.maxValue, typing) {
        if (lastFieldFocused && scroll.maxValue > 0 && !typing) submitArea.bringIntoView()
    }
    val valid = name.isNotBlank() && password.text.isNotEmpty() && (!twoStep || otp.isNotBlank()) && !busy
    fun clearError() { vm.account.authNotice.value = null }
    LaunchedEffect(error, busy) {
        if (error?.needsCode == true && !busy) twoStep = true
    }
    LaunchedEffect(password) {
        snapshotFlow { password.text }.drop(1).collect {
            if (!it.contentEquals(picked?.password)) picked = null
            clearError()
        }
    }
    fun pickPassword() {
        if (busy || picking) return
        focus.clearFocus()
        reveal = false
        picking = true
        scope.launch {
            try {
                val value = passwords.pick() ?: return@launch
                if (shell.nav.currentBackStackEntry !== login || vm.account.username.value != null) return@launch
                // 选择只填入表单。两步验证仍由本人完成，换账号不能沿用上一条动态码。
                name = value.id
                password.setTextAndPlaceCursorAtEnd(value.password)
                picked = value
                otp = ""
                clearError()
            } catch (e: CancellationException) {
                throw e
            } catch (_: NoCredentialException) {
                shell.ui.message("没有找到此应用的已存密码")
            } catch (_: Exception) {
                shell.ui.message("暂时无法打开密码管理器，请手动输入")
            } finally {
                picking = false
            }
        }
    }
    fun submit() {
        if (!valid || vm.account.username.value != null) return
        focus.clearFocus()
        reveal = false
        name = name.trim()
        verified = null
        vm.account.authenticate(name, password.text.toString(), if (twoStep) otp else "") { verified = it }
        otp = ""
    }
    // 1、等待本次核验完成，只有发起请求的登录条目仍在前台时才允许调用系统和交付结果。
    LaunchedEffect(user, authenticating) {
        val account = user ?: return@LaunchedEffect
        if (authenticating) return@LaunchedEffect
        fun current() = shell.nav.currentBackStackEntry === login && vm.account.username.value == account
        if (!login.lifecycle.withResumed { current() }) return@LaunchedEffect
        val unchanged = picked?.let { it.id == name && password.text.contentEquals(it.password) } == true
        picked = null
        if (verified == account && !unchanged && name.isNotBlank() && password.text.isNotEmpty()) {
            verified = null
            try {
                // 2、仅交付用户名和原密码。保存前不能清空输入框，否则旧系统无法读取当前填充值。
                passwords.save(name, password.text.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                shell.ui.message("登录成功，密码未能保存到系统")
            }
        }
        password.clearText()
        // 3、系统窗口返回时重新核对入口。取消保存不撤销登录，不重放站点收藏动作。
        login.lifecycle.withResumed {
            if (!current()) return@withResumed
            if (site) shell.nav.previousBackStackEntry?.savedStateHandle?.set(SITE_AFTER_LOGIN, true)
            shell.back()
        }
    }
    val shape = RoundedCornerShape(16.dp)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface,
        disabledContainerColor = colors.surface, errorContainerColor = colors.surface,
        unfocusedBorderColor = colors.outlineVariant, disabledBorderColor = colors.outlineVariant,
        focusedLeadingIconColor = colors.primary, unfocusedLeadingIconColor = colors.onSurfaceVariant,
    )
    LoginLayout(site, typing, shell::back) { split ->
        RefreshArea(settingsLoading && settings == null, { vm.fetchArtwork(force = true) }) {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                .padding(horizontal = 12.dp, vertical = if (split) 8.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!split) {
                    LoginIntro(site)
                    Spacer(Modifier.height(30.dp))
                }
                OutlinedTextField(name, { name = it; clearError() },
                    Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                    label = { Text("用户名") }, leadingIcon = { Icon(Icons.Rounded.PersonOutline, null) },
                    trailingIcon = if (name.isNotEmpty() && !busy) {
                        { Glyph(Icons.Rounded.Cancel, "清空用户名") { name = ""; clearError() } }
                    } else null,
                    shape = shape, colors = fieldColors, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }))
                Spacer(Modifier.height(10.dp))
                OutlinedSecureTextField(password, Modifier.fillMaxWidth().semantics { contentType = ContentType.Password }
                    .focusRequester(passwordFocus)
                    .onFocusChanged { if (!twoStep) lastFieldFocused = it.isFocused },
                    label = { Text("密码") }, leadingIcon = { Icon(Icons.Rounded.Lock, null) },
                    enabled = !busy, shape = shape, colors = fieldColors,
                    textObfuscationMode = if (reveal) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                    trailingIcon = {
                        Glyph(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            if (reveal) "隐藏密码" else "显示密码", enabled = !busy) { reveal = !reveal }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password,
                        imeAction = if (twoStep) ImeAction.Next else ImeAction.Done),
                    onKeyboardAction = { if (twoStep) codeFocus.requestFocus() else submit() })
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MoonIconLabel({
                        twoStep = !twoStep
                        otp = ""
                        clearError()
                        if (!twoStep) focus.clearFocus()
                    }, enabled = !busy, modifier = Modifier
                        .semantics { stateDescription = if (twoStep) "已展开" else "已收起" }) {
                        Text("两步验证")
                        Icon(if (twoStep) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp))
                    }
                    if (passwords.canPick) MoonIconLabel(::pickPassword, enabled = !busy) {
                        Icon(Icons.Rounded.Key, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("使用已存密码")
                    }
                }
                AnimatedVisibility(twoStep, enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(100))) {
                    OutlinedTextField(otp, { otp = it.filter { ch -> ch in '0'..'9' }; clearError() },
                        Modifier.fillMaxWidth().padding(bottom = 12.dp)
                            .semantics { contentDataType = ContentDataType.None }
                            .focusRequester(codeFocus)
                            .onFocusChanged { lastFieldFocused = it.isFocused },
                        label = { Text("动态验证码") }, leadingIcon = { Icon(Icons.Rounded.Pin, null) },
                        shape = shape, colors = fieldColors, isError = error?.needsCode == true, singleLine = true,
                        enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }))
                    LaunchedEffect(twoStep, busy, error?.needsCode) {
                        if (twoStep && !busy && (error == null || error?.needsCode == true)) {
                            codeFocus.requestFocus()
                            keyboard?.show()
                        }
                    }
                }
                error?.let {
                    Text(it.message, Modifier.fillMaxWidth().padding(bottom = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error, fontSize = 14.sp)
                }
                Button(::submit, Modifier.fillMaxWidth().heightIn(min = 54.dp).bringIntoViewRequester(submitArea), enabled = valid,
                    colors = ButtonDefaults.buttonColors(disabledContainerColor = colors.primary.copy(alpha = .12f),
                        disabledContentColor = colors.primary.copy(alpha = .74f)), shape = shape) {
                    if (authenticating) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.primary)
                        Spacer(Modifier.width(10.dp))
                    }
                    val label = when {
                        authenticating -> "正在登录…"
                        user != null -> "登录成功"
                        else -> "登录"
                    }
                    Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                if (settings?.allow_register == "true") FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ shell.nav.navigate("register") }, enabled = !busy) { Text("注册账号") }
                    TextButton({ shell.nav.navigate("recover") }, enabled = !busy) { Text("忘记密码") }
                }
                if (settings?.googleEnabled == true) GoogleLoginButton(shell, enabled = !busy)
                if (settingsFailed) Text("站点登录选项更新失败，下拉重试", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(15.dp), tint = colors.onSurfaceVariant)
                    Text("密码由系统管理，应用只保存加密的登录凭据", color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}
