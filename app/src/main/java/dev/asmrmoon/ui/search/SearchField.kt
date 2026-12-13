package dev.asmrmoon.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.asmrmoon.ui.theme.colors
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.SegmentedPicker

/** 同页编辑搜索。原生单行输入保留光标、选区、输入法组词与水平滚动。 */
@Composable
internal fun SearchField(
    field: TextFieldValue, requester: FocusRequester, siteWide: Boolean, kind: SearchKind,
    update: (TextFieldValue) -> Unit, setScope: (Boolean) -> Unit, setKind: (SearchKind) -> Unit,
    onFocus: (Boolean) -> Unit, submit: () -> Unit, modifier: Modifier,
) {
    OutlinedTextField(field, update, modifier.fillMaxWidth().focusRequester(requester)
        .onFocusChanged { onFocus(it.isFocused) }, singleLine = true, shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface, unfocusedBorderColor = colors.outlineVariant),
        placeholder = { Text("输入作品或目录名", maxLines = 1) },
        leadingIcon = {
            if (field.text.isEmpty()) Icon(Icons.Rounded.Search, null)
            else Glyph(Icons.AutoMirrored.Rounded.Backspace, "清空关键词") { update(TextFieldValue()) }
        },
        trailingIcon = {
            FilledIconButton(onClick = submit, enabled = field.text.isNotBlank()) {
                Icon(Icons.Rounded.Search, "提交搜索", Modifier.size(20.dp))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }))
    FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SegmentedPicker(listOf("当前目录", "全站"), if (siteWide) 1 else 0) { setScope(it == 1) }
        SegmentedPicker(listOf("全部", "文件夹", "文件"), SearchKind.entries.indexOf(kind)) { setKind(SearchKind.entries[it]) }
    }
}
