package dev.asmrmoon.ui.mine

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.playback.SleepTimer
import dev.asmrmoon.ui.components.GroupDivider
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.TierIcon
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.roseTint
import dev.asmrmoon.ui.theme.skyTint
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.account.Avatar
import dev.asmrmoon.ui.account.LevelRing
import dev.asmrmoon.domain.levelInfo
import dev.asmrmoon.ui.account.AccountMark
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Group
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.player.icon
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.player.speedLabel
import dev.asmrmoon.ui.player.timerLabel
import dev.asmrmoon.util.duration
import kotlinx.coroutines.CancellationException

@Composable
internal fun MineScreen(shell: Shell) {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val busy by vm.account.authBusy.collectAsStateWithLifecycle()
    val recent by vm.library.recent.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val files by vm.offline.collectAsStateWithLifecycle()
    val options by vm.player.options.collectAsStateWithLifecycle()
    val timer by vm.player.timer.collectAsStateWithLifecycle()
    var stats by remember(user) { mutableStateOf(vm.account.cachedListening()) }
    var profile by remember(user) { mutableStateOf(vm.account.cachedProfile()) }
    var refresh by remember(user) { mutableIntStateOf(0) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(user, refresh) {
        updating = user != null
        if (user != null) try {
            profile = vm.account.profile(refresh > 0)
            stats = vm.account.listening(refresh > 0)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { shell.ui.message("资料暂时不可用，下拉重试") }
        finally { updating = false }
    }
    PageList(shell, "我的", light = PageLight.Mine, actions = {
        if (user != null) dev.asmrmoon.ui.community.InboxBell(shell)
        Glyph(Icons.Outlined.Settings, "设置") { shell.nav.navigate("settings") { launchSingleTop = true } } },
        refreshing = updating, refresh = if (user == null) null else ({ refresh++ })) {
        item {
            val short = dev.asmrmoon.ui.components.isShortLandscape()
            val account: @Composable () -> Unit = {
                val press = rememberPress(user)
                Row(Modifier.fillMaxWidth().pressClick(press, enabled = !busy) { shell.account() }
                    .padding(vertical = if (short) 6.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val level = remember(stats) { stats?.levelInfo() }
                    if (user == null) AccountMark(Modifier.size(56.dp).artworkPress(press, RoundedCornerShape(23)))
                    else LevelRing(level?.progress) {
                        Box(Modifier.artworkPress(press, CircleShape)) { Avatar(user, profile) }
                    }
                    Column(Modifier.weight(1f)) {
                        NameText(when { busy -> "正在验证账号"; user == "已保存的账号" -> "账号待验证"
                            else -> user ?: "登录 ASMR Moon" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        val info = stats
                        FlowRow(Modifier.padding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            if (level != null) Row(Modifier.background(colors.surfaceVariant, RoundedCornerShape(7.dp))
                                .padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TierIcon(level.level, 16.dp)
                                Text("Lv.${level.level}  ${level.name}", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                            }
                            val seconds = info?.actual_played_seconds ?: info?.played_seconds
                            Label(when {
                                seconds != null -> "已听 " + duration(seconds.toLong())
                                busy -> "请稍候"
                                user == null -> "游客可收听并使用本地收藏"
                                else -> "查看个人资料"
                            }, lines = 2)
                        }
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
            val library: @Composable () -> Unit = {
                Group {
                    // 统一从本地标签进入，游客也能直接查看。站点收藏按页加载，入口不显示单侧数量。
                    MenuRow(Icons.Rounded.FavoriteBorder, "我的收藏", tint = roseTint) {
                        shell.nav.navigate("library/local") { launchSingleTop = true }
                    }
                    GroupDivider()
                    val playlists by vm.playlists.items.collectAsStateWithLifecycle()
                    MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, "我的歌单", playlists.size.toString()) { shell.nav.navigate("playlists") }
                    GroupDivider()
                    MenuRow(Icons.Rounded.History, "播放历史", recent.size.toString()) { shell.nav.navigate("library/history") }
                    GroupDivider()
                    val device by vm.device.index.collectAsStateWithLifecycle()
                    MenuRow(Icons.Rounded.LibraryMusic, "本地媒体", device?.size?.toString().orEmpty(), skyTint) {
                        shell.nav.navigate("device") { launchSingleTop = true }
                    }
                    GroupDivider()
                    MenuRow(Icons.Rounded.Download, "本地下载",
                        if (downloads.isEmpty()) files.size.toString() else "${downloads.size} 个任务", skyTint) {
                        shell.nav.navigate("downloads") { launchSingleTop = true }
                    }
                    if (user != null) {
                        GroupDivider()
                        MenuRow(Icons.Outlined.Group, "我的社区", "评论与通知", colors.secondary) { shell.ui.community = true }
                    }
                }
            }
            val preferences: @Composable () -> Unit = {
                Group {
                    MenuRow(Icons.Rounded.Bedtime, "睡眠定时", if (timer == SleepTimer.Off) "未开启" else timerLabel(timer)) { shell.panel(Panel.Timer) }
                    GroupDivider()
                    MenuRow(Icons.Rounded.Speed, "播放倍速", speedLabel(options.speed), skyTint) { shell.panel(Panel.Speed) }
                    GroupDivider()
                    MenuRow(options.mode.icon, "播放模式", options.mode.title, colors.secondary) { shell.panel(Panel.ModePicker) }
                }
            }
            // 两栏共用一个纵向滚动容器，避免独立滚动与下拉刷新抢占手势。
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (short && maxWidth >= 600.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column(Modifier.weight(1f)) { account(); preferences() }
                        Column(Modifier.weight(1f)) { library() }
                    }
                } else Column {
                    account()
                    library()
                    Section("收听偏好")
                    preferences()
                }
            }
        }
    }
}
