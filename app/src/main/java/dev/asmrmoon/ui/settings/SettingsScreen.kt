package dev.asmrmoon.ui.settings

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.ui.components.Group
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun SettingsScreen(shell: Shell) {
    val vm = shell.vm
    val appearance by vm.settings.appearance.collectAsStateWithLifecycle()
    val sync by vm.settings.sync.collectAsStateWithLifecycle()
    val grid by vm.settings.grid.collectAsStateWithLifecycle()
    PageList(shell, "设置", back = true) {
        item {
            Section("显示")
            Group {
                MenuRow(Icons.Rounded.Palette, "外观", appearance.title) { shell.panel(Panel.Theme) }
                SettingsToggle("网格视图", grid, vm.settings::setGrid, "适用于子目录、搜索、收藏和历史。世界首页始终使用列表。")
            }
        }
        item {
            Section("数据与存储")
            Group {
                SettingsToggle("同步听音时长到站点", sync, vm.settings::enableSync)
                MenuRow(Icons.Rounded.Storage, "缓存管理") { shell.panel(Panel.Cache) }
            }
        }
        item {
            Section("支持")
            Group {
                MenuRow(Icons.Rounded.Wifi, "网络帮助") { shell.panel(Panel.Help) }
                MenuRow(Icons.Rounded.Info, "关于") { shell.panel(Panel.About) }
            }
        }
    }
}

@Composable
private fun SettingsToggle(title: String, checked: Boolean, change: (Boolean) -> Unit, hint: String? = null) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch,
        onValueChange = change).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title)
            if (hint != null) Text(hint, fontSize = 12.sp, lineHeight = 17.sp, color = colors.onSurfaceVariant)
        }
        Switch(checked, null)
    }
}
