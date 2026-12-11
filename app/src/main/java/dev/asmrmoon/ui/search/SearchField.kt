package dev.asmrmoon.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun SearchField(field: TextFieldValue, requester: FocusRequester, update: (TextFieldValue) -> Unit, submit: () -> Unit) {
    TextField(field, update, Modifier.fillMaxWidth().focusRequester(requester),
        placeholder = { Text("搜索作品或作者") }, singleLine = true, shape = RoundedCornerShape(16.dp),
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = { if (field.text.isNotEmpty()) Glyph(Icons.Rounded.Close, "清除") { update(TextFieldValue()) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }))
}
