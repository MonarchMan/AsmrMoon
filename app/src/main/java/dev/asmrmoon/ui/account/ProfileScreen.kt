package dev.asmrmoon.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import dev.asmrmoon.ui.components.Group
import dev.asmrmoon.ui.components.GroupDivider
import dev.asmrmoon.ui.theme.skyTint
import dev.asmrmoon.ui.components.MenuRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.asmrmoon.model.Account
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable
internal fun ProfileScreen(shell: Shell) {
    val vm = shell.vm
    val username by vm.account.username.collectAsStateWithLifecycle()
    val busy by vm.account.authBusy.collectAsStateWithLifecycle()
    val sync by vm.settings.sync.collectAsStateWithLifecycle()
    val user = username ?: return
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var account by remember(user) { mutableStateOf(vm.account.cachedProfile()) }
    var stats by remember(user) { mutableStateOf(vm.account.cachedListening()) }
    var error by remember(user) { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(user, refresh) {
        loading = true
        error = null
        try {
            account = vm.account.profile(refresh > 0)
            stats = vm.account.listening(refresh > 0)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = describe(e)
        } finally { loading = false }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("退出登录？") },
        text = { Text("当前播放将停止。本机收藏、历史和断点会保留。") },
        confirmButton = { TextButton({ confirm = false; vm.account.authenticate("", "", "") }) { Text("退出登录") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Header("个人中心", shell::back) { dev.asmrmoon.ui.community.InboxBell(shell) }
        RefreshArea(loading && refresh > 0, { refresh++ }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    Box(Modifier.clickable { shell.nav.navigate("security") }) { Avatar(user, account) }
                    Column(Modifier.weight(1f)) {
                        Text(account?.username ?: user, style = MaterialTheme.typography.headlineSmall)
                        Label("个人账号")
                    }
                }
                if (loading && account == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { RetryHint(it) }
                Group {
                    MenuRow(Icons.Rounded.ManageAccounts, "资料与安全") { shell.nav.navigate("security") }
                    GroupDivider()
                    MenuRow(Icons.Rounded.Devices, "登录设备", tint = skyTint) { shell.nav.navigate("devices") }
                }
                stats?.let { LevelCard(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("同步听音时长到站点", Modifier.weight(1f))
                    Switch(sync, vm.settings::enableSync)
                }
                FilledTonalButton({ shell.nav.navigate("library/site") }, Modifier.fillMaxWidth()) { Text("站点收藏") }
                TextButton({ shell.ui.community = true }, Modifier.fillMaxWidth()) { Text("我的社区 · 评论与通知") }
                HorizontalDivider()
                TextButton({ confirm = true }, Modifier.fillMaxWidth(), enabled = !busy) {
                    Text("退出登录", color = colors.error)
                }
            }
        }
    }
}

@Composable
internal fun Avatar(username: String?, account: Account?) {
        Box(Modifier.size(60.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center) {
            Text(username?.take(1) ?: "月", style = MaterialTheme.typography.headlineSmall)
            val avatar = account?.avatar_large?.ifBlank { null } ?: account?.avatar
            if (!avatar.isNullOrBlank()) {
                val url = "https://asmrmoon.com/".toHttpUrl().resolve(avatar)
                if (url?.isHttps == true) AsyncImage(url.toString(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
}
