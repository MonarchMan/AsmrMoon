package dev.asmrmoon.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dev.asmrmoon.ui.components.ChoiceMenu
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MenuRowInset

/** 沿用设置行收起样式。点击整行从右侧当前值处展开，不改变其他设置的位置。 */
@Composable
internal fun <T> SettingsChoice(
    icon: ImageVector, title: String, choices: List<T>, value: T, label: (T) -> String,
    compact: Boolean = false, select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        MenuRow(icon, title, label(value)) { expanded = true }
        Box(Modifier.matchParentSize().padding(horizontal = MenuRowInset)) {
            ChoiceMenu(title, expanded, choices, value, label, { expanded = false }, compact, select = select)
        }
    }
}
