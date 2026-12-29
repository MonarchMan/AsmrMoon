package dev.asmrmoon.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.asmrmoon.ui.theme.colors
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.MoonIconButton
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.isShortLandscape

/** 同页编辑搜索。原生单行输入保留光标、选区、输入法组词与水平滚动。 */
@Composable
internal fun SearchField(
    field: TextFieldValue, requester: FocusRequester, siteWide: Boolean, kind: SearchKind,
    update: (TextFieldValue) -> Unit, setScope: (Boolean) -> Unit, setKind: (SearchKind) -> Unit,
    onFocus: (Boolean) -> Unit, submit: () -> Unit, modifier: Modifier, compactEditing: Boolean,
) {
    SearchLine(modifier, filters = {
        SegmentedPicker(listOf("当前目录", "全站"), if (siteWide) 1 else 0) { setScope(it == 1) }
        SegmentedPicker(listOf("全部", "文件夹", "文件"), SearchKind.entries.indexOf(kind)) { setKind(SearchKind.entries[it]) }
    }) {
        OutlinedTextField(field, update, Modifier.fillMaxWidth().focusRequester(requester)
            .onFocusChanged { onFocus(it.isFocused) }, singleLine = true, shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = colors.surface,
                unfocusedContainerColor = colors.surface, unfocusedBorderColor = colors.outlineVariant),
            placeholder = { Text("输入作品或目录名", maxLines = 1) },
            leadingIcon = {
                if (field.text.isEmpty()) Icon(Icons.Rounded.Search, null)
                else Glyph(Icons.AutoMirrored.Rounded.Backspace, "清空关键词") { update(TextFieldValue()) }
            },
            trailingIcon = {
                // 横屏编辑时复用提交键的原位置，给窄窗口保留输入宽度和光标空间。
                val enabled = compactEditing || field.text.isNotBlank()
                val plate = if (enabled) colors.primary else colors.onSurface.copy(alpha = .12f)
                MoonIconButton(submit, enabled = enabled,
                    contentColor = if (enabled) colors.onPrimary else colors.onSurface) {
                    Box(Modifier.size(40.dp).background(plate, CircleShape), contentAlignment = Alignment.Center) {
                        if (compactEditing) Icon(Icons.Rounded.KeyboardHide, "收起键盘，保留搜索", Modifier.size(22.dp))
                        else Icon(Icons.Rounded.Search, "提交搜索", Modifier.size(20.dp))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }))
    }
}

/** 横竖屏共用同一输入节点和光标。先测量筛选项的实际宽度，避免大字号挤掉输入框。 */
@Composable
private fun SearchLine(modifier: Modifier, filters: @Composable () -> Unit, input: @Composable () -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val short = isShortLandscape()
    val gap = 8.dp
    Layout(modifier = modifier.fillMaxWidth(), content = {
        Box { input() }
        if (short) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(gap)) { filters() }
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(4.dp)) { filters() }
    }) { (inputBox, options), constraints ->
        val width = constraints.maxWidth
        val bounds = constraints.copy(minWidth = 0, minHeight = 0)
        // 1、矮横屏尽可能保持单行，右侧筛选独立横滑。过窄的窗口仍允许上下两行。
        val room = width - gap.roundToPx() - 200.dp.roundToPx()
        val canShare = window.width > window.height && room >= 96.dp.roundToPx()
        val track = options.measure(if (short && canShare) bounds.copy(maxWidth = room) else bounds)
        val inline = canShare && track.width <= room
        // 2、同排时输入框占用剩余宽度，分行时两个区域都从起始边排列。
        val editor = inputBox.measure(bounds.copy(maxWidth = if (inline) width - track.width - gap.roundToPx() else width))
        val second = editor.height + 4.dp.roundToPx()
        val height = constraints.constrainHeight(if (inline) maxOf(editor.height, track.height) else second + track.height)
        layout(width, height) {
            editor.placeRelative(0, if (inline) (height - editor.height) / 2 else 0)
            if (inline) track.placeRelative(width - track.width, (height - track.height) / 2)
            else track.placeRelative(0, second)
        }
    }
}
