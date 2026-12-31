package dev.asmrmoon.ui.mine

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.ResourceGlyph
import dev.asmrmoon.ui.components.ResourceLabel
import dev.asmrmoon.ui.components.ResourcePlaceholder
import dev.asmrmoon.ui.components.ResourceTitle
import dev.asmrmoon.ui.components.rowPress
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

/** 损坏文件只提供修复和删除。批量选择时与正常文件共用选择集合，点整行只切换选中状态。 */
@Composable
internal fun DamagedDownload(shell: Shell, file: Offline, task: Transfer?, checked: Boolean?,
    toggle: () -> Unit, delete: () -> Unit) {
    val entry = file.entry
    val parent = file.path.substringBeforeLast('/', "")
    var confirm by remember(file.uri) { mutableStateOf(false) }
    val selection = if (checked == null) Modifier else Modifier.rowPress(onClick = toggle)
    Row(Modifier.fillMaxWidth().then(selection).heightIn(min = ResourceListStyle.rowHeight),
        verticalAlignment = Alignment.CenterVertically) {
        ResourcePlaceholder(Icons.Rounded.ErrorOutline, colors.error)
        Column(Modifier.weight(1f).padding(horizontal = ResourceListStyle.gap, vertical = ResourceListStyle.textPadding)) {
            ResourceTitle(file.name)
            ResourceLabel("文件损坏", color = colors.error)
        }
        if (checked != null) DownloadCheckbox(checked)
        else {
            // 1、已有单项任务只允许同账号手动恢复，不创建两份传输。
            val busy = task?.status == "queued" || task?.status == "running"
            if (entry != null || parent.isNotEmpty()) TextButton(
                enabled = !busy, modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    when {
                        entry == null -> confirm = true
                        task == null -> shell.vm.download(entry)
                        shell.vm.account.authBusy.value -> shell.ui.message("请等待账号验证完成")
                        task.owner != shell.vm.account.username.value -> shell.ui.message("请切回下载时的账号再重试")
                        else -> shell.vm.changeDownload(task.id, "queued")
                    }
                }) {
                Text(when {
                    entry == null -> "检查更新"
                    busy -> "修复中"
                    task?.status == "paused" -> "继续下载"
                    else -> "重新下载"
                })
            }
            ResourceGlyph(Icons.Rounded.DeleteOutline, "删除", action = delete)
        }
    }
    // 2、附件由目录任务下载。检查可能下载同目录其他文件，先说明范围并征得确认。
    if (confirm) FormDialog(onDismissRequest = { confirm = false },
        title = { Text("检查目录更新？") },
        text = { Text("将修复损坏的附件，并下载「${parent.substringAfterLast('/')}」及其子目录中新增或更新的文件。") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            shell.vm.download(MediaEntry(parent, MediaType.FOLDER))
        }) { Text("检查更新") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
