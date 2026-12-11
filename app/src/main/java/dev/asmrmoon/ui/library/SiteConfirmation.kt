package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.Label

@Composable
fun SiteConfirmation(action: SiteAction, site: SiteState, username: String?) {
    AlertDialog(onDismissRequest = site::dismiss, title = { Text("站点收藏") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (username != null) Label("站点账号 · $username")
                Text(action.item.name)
                if (action.error != null) Text(action.error, color = MaterialTheme.colorScheme.error)
                else if (action.saved == null || action.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Text(if (action.saved) "从站点收藏中移除？本地收藏不受影响。" else "将此项目收藏到当前站点账号？")
            }
        },
        confirmButton = {
            if (action.saved != null || action.error != null)
                Button(enabled = !action.busy, onClick = site::confirm) {
                    Text(when (action.saved) { true -> "移除"; false -> "加入收藏"; null -> "重新检查" })
                }
        },
        dismissButton = { TextButton(enabled = !action.busy, onClick = site::dismiss) { Text("取消") } })
}
