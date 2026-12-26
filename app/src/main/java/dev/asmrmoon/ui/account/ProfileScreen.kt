package dev.asmrmoon.ui.account

import androidx.compose.foundation.background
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
import dev.asmrmoon.data.remote.dto.Listening
import dev.asmrmoon.model.Account
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl

/** 资料与等级共用一次刷新，横屏下同一滚动区域内并排展示。 */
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
    // 旋转时移动同一张卡片，保留等级详情的展开状态和圆环进度。切换账号时重建。
    val levelCard = remember(user) { movableContentOf<Listening> { LevelCard(it) } }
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
        RefreshArea(loading, { refresh++ }) {
            val identity: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    val press = rememberPress(user)
                    Box(Modifier.pressClick(press) { shell.nav.navigate("security") }
                        .artworkPress(press, CircleShape)) { Avatar(user, account) }
                    Column(Modifier.weight(1f)) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) { NameText(account?.username ?: user) }
                        Label("个人账号")
                    }
                }
                error?.let { RetryHint(it) }
                Group {
                    MenuRow(Icons.Rounded.ManageAccounts, "资料与安全") { shell.nav.navigate("security") }
                    GroupDivider()
                    MenuRow(Icons.Rounded.Devices, "登录设备", tint = skyTint) { shell.nav.navigate("devices") }
                }
            }
            val actions: @Composable () -> Unit = {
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
            BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val listening = stats
                if (isShortLandscape() && maxWidth >= 600.dp && listening != null) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            identity()
                            actions()
                        }
                        Box(Modifier.weight(1f)) { levelCard(listening) }
                    }
                } else Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    identity()
                    if (listening != null) levelCard(listening)
                    actions()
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
