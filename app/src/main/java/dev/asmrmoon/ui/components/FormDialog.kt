package dev.asmrmoon.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * 输入弹窗统一管理纵向滚动，沿用调用方的安全策略和关闭条件。没有正文时传 null，避免额外留白。
 * 矮窗口内固定标题、按钮会挤掉整个输入框，因此让三者共用滚动范围。
 */
@Composable
internal fun FormDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: @Composable () -> Unit,
    text: (@Composable () -> Unit)?,
    properties: DialogProperties? = null,
    singleField: Boolean = false,
) {
    val compact = isShortLandscape()
    if (!compact) {
        AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, icon = icon,
            title = title, text = if (text == null) null else ({
                Column(Modifier.verticalScroll(rememberScrollState())) { text() }
            }),
            properties = properties ?: DialogProperties())
        return
    }
    val bounds = if (singleField) Modifier.width(520.dp) else Modifier
    // 部分系统将横屏对话框限制为 320 dp。单行编辑需要更宽的内容区，显式安全策略仍由调用方决定。
    val window = properties ?: DialogProperties(usePlatformDefaultWidth = !singleField)
    BasicAlertDialog(onDismissRequest, modifier = bounds.imePadding(), properties = window) {
        Surface(shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor) {
            BoxWithConstraints(if (singleField) Modifier.fillMaxWidth() else Modifier) {
                // 横屏键盘上方可能只剩一行。单字段弹窗始终使用相同的输入节点，避免键盘开合时丢失焦点。
                val inline = singleField && maxWidth >= 380.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val crowded = inline && maxHeight < 132.dp
                Column(Modifier.verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = if (crowded) 2.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!crowded) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (icon != null) CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                            icon()
                        }
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                        }
                    }
                    val body: @Composable () -> Unit = {
                        if (text != null) CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                        }
                    }
                    val buttons: @Composable () -> Unit = {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                    if (inline) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { body() }
                        buttons()
                    } else {
                        body()
                        FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                            buttons()
                        }
                    }
                }
            }
        }
    }
}
