package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

/** 横屏键盘可能只给正文留下一个输入框的高度，编辑期间让标题暂时让出这一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun compactSearch(focused: Boolean): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return focused && size.width > size.height && WindowInsets.isImeVisible
}

/** 本机资源原地过滤，不向站点发起搜索，也不写入站点搜索历史。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalSearch(shell: Shell, value: String, hint: String, update: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var active by remember { mutableStateOf(false) }
    val ime = WindowInsets.isImeVisible
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(ime, active) {
        // 系统返回可能只收起输入法，保留筛选词并恢复迷你播放器。
        if (active && shown && !ime) focus.clearFocus()
        shown = active && ime
    }
    if (active) DisposableEffect(shell.ui) {
        shell.ui.searchFocused = true
        onDispose { shell.ui.searchFocused = false }
    }
    OutlinedTextField(value, update, Modifier.fillMaxWidth().padding(vertical = 6.dp)
        .onFocusChanged { active = it.isFocused }, singleLine = true, shape = RoundedCornerShape(16.dp),
        leadingIcon = {
            if (compactSearch(active)) Glyph(Icons.Rounded.KeyboardHide, "收起键盘") { focus.clearFocus() }
            else Icon(Icons.Rounded.Search, null)
        },
        placeholder = { Text(hint, maxLines = 1) },
        trailingIcon = if (value.isEmpty()) null else ({ Glyph(Icons.Rounded.Close, "清空关键词") { update("") } }),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface, unfocusedBorderColor = colors.outlineVariant),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
}
