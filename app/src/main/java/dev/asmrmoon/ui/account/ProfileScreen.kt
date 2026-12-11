package dev.asmrmoon.ui.account

import androidx.compose.foundation.background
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
import dev.asmrmoon.util.duration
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
        Header("个人中心", shell::back)
        RefreshArea(loading && refresh > 0, { refresh++ }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                    Avatar(user, account)
                    Column(Modifier.weight(1f)) {
                        Text(account?.username ?: user, style = MaterialTheme.typography.headlineSmall)
                        stats?.let { s -> Label(listOfNotNull(s.tier?.let { "Lv.$it" },
                            s.tier_name_zh?.ifBlank { null } ?: s.tier_name).joinToString(" · ")) }
                    }
                }
                if (loading && account == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { RetryHint(it) }
                stats?.let { s ->
                    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surface) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Label("站点听音时长")
                            (s.actual_played_seconds ?: s.played_seconds)?.let {
                                Text(duration(it.toLong()), style = MaterialTheme.typography.headlineSmall)
                            }
                            val goal = s.next_threshold
                            val played = s.played_seconds
                            if (goal != null && goal > 0 && played != null) {
                                LinearProgressIndicator({ (played / goal).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                                Label("距下一级还需 " + duration(kotlin.math.ceil(goal - played).toLong().coerceAtLeast(0)))
                            }
                        }
                    }
                }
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
