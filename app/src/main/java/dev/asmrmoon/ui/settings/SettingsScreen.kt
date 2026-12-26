package dev.asmrmoon.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.model.Appearance
import dev.asmrmoon.model.BufferDuration
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.ui.components.Group
import dev.asmrmoon.ui.components.GroupDivider
import dev.asmrmoon.ui.components.MenuIcon
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell

/** 设置页订阅当前偏好，选项菜单在各自的设置行内管理开关状态。 */
@Composable
internal fun SettingsScreen(shell: Shell) {
    val vm = shell.vm
    val appearance = vm.settings.appearance.collectAsStateWithLifecycle().value ?: return
    val sync by vm.settings.sync.collectAsStateWithLifecycle()
    val grid by vm.settings.grid.collectAsStateWithLifecycle()
    val user by vm.account.username.collectAsStateWithLifecycle()
    PageList(shell, "设置", back = true) {
        item {
            Section("显示")
            Group {
                SettingsChoice(Icons.Rounded.Palette, "外观", Appearance.entries, appearance, Appearance::title,
                    select = vm.settings::changeAppearance)
                GroupDivider()
                SettingsToggle(Icons.Rounded.GridView, "网格视图", grid, vm.settings::setGrid)
            }
        }
        item {
            Section("消息通知")
            Group {
                val account = user?.takeUnless { it == "已保存的账号" }
                if (account == null) MenuRow(Icons.Rounded.NotificationsNone, "登录后设置社区提醒") { shell.account() }
                else key(account) { AlertToggle(shell, account) }
            }
            Section("数据与存储")
            Group {
                val files by vm.offline.collectAsStateWithLifecycle()
                val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current,
                    files.values.sumOf { it.size })
                MenuRow(Icons.Rounded.Download, "本地下载", size) { shell.nav.navigate("downloads") }
                GroupDivider()
                MenuRow(Icons.Rounded.Tune, "下载设置与空间") { shell.nav.navigate("downloadSettings") }
                GroupDivider()
                val destination by vm.settings.destination.collectAsStateWithLifecycle()
                SettingsChoice(Icons.Rounded.FavoriteBorder, "收藏位置", FavoriteDestination.entries,
                    destination, FavoriteDestination::title, select = vm.settings::setDestination)
                GroupDivider()
                SettingsToggle(Icons.Rounded.Sync, "同步听音时长到站点", sync, vm.settings::enableSync)
                GroupDivider()
                val duration by vm.settings.bufferDuration.collectAsStateWithLifecycle()
                SettingsChoice(Icons.Rounded.Timelapse, "播放缓存时长", BufferDuration.entries, duration,
                    { "${it.minutes} 分钟" }, compact = true, select = vm.settings::setBufferDuration)
                GroupDivider()
                MenuRow(Icons.Rounded.Storage, "缓存管理") { shell.panel(Panel.Cache) }
            }
        }
        item {
            Section("支持")
            Group {
                MenuRow(Icons.Rounded.Wifi, "网络帮助") { shell.panel(Panel.Help) }
                GroupDivider()
                MenuRow(Icons.Rounded.Info, "关于") { shell.panel(Panel.About) }
            }
        }
    }
}

@Composable
private fun AlertToggle(shell: Shell, user: String) {
    val alerts = shell.vm.alerts
    var enabled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(user) {
        enabled = alerts.enabled(user) && alerts.allowed()
        onPauseOrDispose { }
    }
    fun enable() {
        if (shell.vm.account.username.value != user) return
        enabled = alerts.enable(user)
        if (!enabled) shell.ui.message("请在系统设置中允许社区消息通知")
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enable() else shell.ui.message("未开启系统通知，仍可在应用内查看消息")
    }
    SettingsToggle(Icons.Rounded.NotificationsNone, "社区消息提醒", enabled) { requested ->
        if (!requested) { alerts.disable(); enabled = false }
        else if (Build.VERSION.SDK_INT >= 33 && !alerts.allowed()) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else enable()
    }
}

/** 设置开关整行可点，标题与开关共享同一个无障碍操作。 */
@Composable
internal fun SettingsToggle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String,
    checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch,
        onValueChange = change).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        MenuIcon(icon)
        Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f).padding(end = 10.dp), fontSize = 15.sp)
        Switch(checked, null)
    }
}
