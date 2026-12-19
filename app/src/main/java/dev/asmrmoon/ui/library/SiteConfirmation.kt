package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.Label

@Composable
fun SiteConfirmation(action: SiteAction, site: SiteState, username: String?) {
    val target = if (action.localSaved == null) "站点收藏" else "本地和站点收藏"
    FormDialog(onDismissRequest = site::dismiss, title = { Text(target) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (username != null) Label("站点账号 · $username")
                Text(action.item.name)
                if (action.error != null) Text(action.error, color = MaterialTheme.colorScheme.error)
                else if (action.saved == null || action.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Text(if (action.add) "加入${target}？" else "从${target}移除？")
            }
        },
        confirmButton = {
            if (action.saved != null || action.error != null)
                Button(enabled = !action.busy, onClick = site::confirm) {
                    Text(when { action.saved == null -> "重新检查"; action.add -> "加入收藏"; else -> "移除" })
                }
        },
        dismissButton = { TextButton(enabled = !action.busy, onClick = site::dismiss) { Text("取消") } })
}
