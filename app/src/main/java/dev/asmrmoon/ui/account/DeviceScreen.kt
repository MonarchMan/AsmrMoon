package dev.asmrmoon.ui.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.repository.Device
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

/** 设备按本机优先排列，只为明确识别出的其他在线设备展示操作。 */
@Composable
internal fun DeviceScreen(shell: Shell) {
    val account = shell.vm.account
    val user by account.username.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var rows by remember(user) { mutableStateOf<List<Device>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var target by remember(user) { mutableStateOf<Device?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(user, retry) {
        if (user == null) return@LaunchedEffect
        loading = true
        error = null
        try { rows = account.devices() }
        catch (e: Exception) { ensureActive(); error = describe(e) }
        finally { loading = false }
    }
    target?.let { device ->
        AlertDialog(onDismissRequest = { target = null }, title = { Text("让这台设备退出登录？") },
            text = { Text(device.agent.ifBlank { "其他设备" } + "\n退出后，该设备需要重新登录。") },
            confirmButton = { TextButton({
                target = null
                loading = true
                scope.launch {
                    try {
                        account.evict(device)
                        shell.ui.message("已退出所选设备")
                        retry++
                    } catch (e: Exception) { ensureActive(); error = "设备状态可能已变更，请下拉刷新" }
                    finally { loading = false }
                }
            }) { Text("退出该设备") } },
            dismissButton = { TextButton({ target = null }) { Text("取消") } })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Header("登录设备", shell::back)
        RefreshArea(loading, { if (!loading) retry++ }) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    error?.let { RetryHint(it) }
                    if (rows?.isEmpty() == true) Text("暂无设备记录")
                    if (!rows.isNullOrEmpty() && rows.orEmpty().none { it.here })
                        Text("未能识别本机。重新登录后可管理其他设备。")
                }
                items(rows.orEmpty()) { row ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(if (row.here) "本机" else if (row.active) "在线" else "已离线", style = MaterialTheme.typography.titleMedium)
                            NameText(row.agent.ifBlank { "未知设备" })
                            row.lastActive?.takeIf { it in 1..253402300799L }?.let {
                                Label("最近活动 " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it * 1000)))
                            }
                        }
                        if (row.canEvict) TextButton({ target = row }, enabled = !loading && error == null) { Text("退出") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
