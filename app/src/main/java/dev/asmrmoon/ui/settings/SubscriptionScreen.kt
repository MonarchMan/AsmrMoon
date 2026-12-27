package dev.asmrmoon.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.local.entity.Subscription
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private val filters = listOf("all", "audio", "video")
private val titles = listOf("全部", "音频", "视频")
private val batches = listOf(1, 3, 5, 10, 20)

/** 在作者或目录的更多菜单设置规则。首次默认只观察，不自动批量补下旧作。 */
@Composable
internal fun SubscriptionEditor(shell: Shell, path: String, current: Subscription?, close: () -> Unit) {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val initialUser = remember { user }
    var option by rememberSaveable { mutableIntStateOf(filters.indexOf(current?.filter).coerceAtLeast(0)) }
    var batch by rememberSaveable { mutableIntStateOf(current?.batch ?: 3) }
    var history by rememberSaveable { mutableStateOf(false) }
    FormDialog(onDismissRequest = close, title = { Text(if (current == null) "订阅下载" else "编辑订阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NameText(path.substringAfterLast('/'))
                Label("包含所有子目录。约每 6 小时检查一次，仅在 Wi-Fi 下下载，实际时间由系统决定。", lines = 5)
                SegmentedPicker(titles, option) { option = it }
                SettingsChoice(Icons.Rounded.Download, "每次最多", batches, batch, { "$it 项" }, compact = true) { batch = it }
                if (current == null) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).rowContour().toggleable(history, role = Role.Checkbox) {
                        history = it
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(history, null)
                        Spacer(Modifier.width(10.dp))
                        Text("补下已有作品")
                    }
                    Label(if (history) "按修改时间从新到旧分批补齐。"
                        else "首次检查只记录当前作品，之后下载新增或更新的作品。", lines = 4)
                }
            }
        }, confirmButton = {
            TextButton(enabled = user == initialUser && user != "已保存的账号", onClick = {
                val rule = current ?: Subscription(UUID.randomUUID().toString(), user, path, initialized = history)
                shell.vm.saveSubscription(rule.copy(filter = filters[option], batch = batch))
                close()
            }) { Text(if (current == null) "确认订阅" else "保存") }
        }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

/** 管理页只显示当前身份的规则，暂停检查不干预已入队任务。 */
@Composable
internal fun SubscriptionScreen(shell: Shell) {
    val rules by shell.vm.subscriptions.collectAsStateWithLifecycle()
    val checking by shell.vm.checking.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<String?>(null) }
    rules.find { it.id == edit }?.let { SubscriptionEditor(shell, it.path, it) { edit = null } }
    rules.find { it.id == remove }?.let { rule ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("取消订阅？") },
            text = { Text("将取消此订阅尚未完成的任务，保留已下载作品和手动下载任务。") },
            confirmButton = { TextButton(onClick = { shell.vm.unsubscribe(rule.id); remove = null }) { Text("取消订阅") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("返回") } })
    }
    PageList(shell, "订阅下载", back = true) {
        item {
            Label(if (rules.isEmpty()) "暂无订阅。在「世界」打开作者或目录，点右上角的「更多操作」选择「订阅下载」。"
                else "仅 Wi-Fi · 约每 6 小时检查。暂停检查不影响已加入的任务。结果提醒沿用下载通知设置。",
                Modifier.padding(vertical = 16.dp), lines = 5)
        }
        items(rules, key = { it.id }) { rule ->
            Group {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            NameText(rule.path.substringAfterLast('/'))
                            // 路径可以省略，媒体类型始终可见。批次上限只在编辑时展示。
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Label(rule.path.substringBeforeLast('/').ifEmpty { "/" }, Modifier.weight(1f, fill = false))
                                Label(" · " + titles[filters.indexOf(rule.filter).coerceAtLeast(0)])
                            }
                        }
                        Glyph(Icons.Rounded.Edit, "编辑订阅") { edit = rule.id }
                        Glyph(Icons.Rounded.DeleteOutline, "取消订阅") { remove = rule.id }
                    }
                    if (rule.checkedAt > 0) Label("上次检查 " +
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(rule.checkedAt)))
                    when {
                        !rule.enabled -> Label("已暂停")
                        rule.id == checking -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        else -> Label(rule.message ?: "等待首次检查", lines = 3)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { shell.vm.saveSubscription(rule.copy(enabled = !rule.enabled)) }) {
                            Text(if (rule.enabled) "暂停检查" else "恢复检查")
                        }
                        TextButton(enabled = checking == null && rule.enabled, onClick = { shell.vm.checkSubscription(rule.id) }) {
                            Text("立即检查")
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
