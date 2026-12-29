package dev.asmrmoon.ui.listen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.*
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.theme.pageLight
import dev.asmrmoon.ui.world.BatchFrame
import dev.asmrmoon.ui.world.BrowseChrome
import java.time.LocalDate
import kotlinx.coroutines.launch

/** 只有子页面发起查询，切到其他根栈或返回首页时取消未完成的读取。 */
@Composable
internal fun UpdatesScreen(shell: Shell, category: UpdateCategory) {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val busy by shell.vm.account.authBusy.collectAsStateWithLifecycle()
    val model = shell.vm.updates.page(category, user)
    // 页面恢复使用稳定的分类和账号，不把进程内对象的哈希当作保存键。
    key(category.name, user, model.epoch) {
        LaunchedEffect(model, busy) { if (!busy) model.request() }
        UpdatesContent(shell, category, model, busy)
    }
}

/** 作品行、播放顺序、全选范围都从同一个按作者归组的当天列表产生。 */
@Composable
private fun UpdatesContent(shell: Shell, category: UpdateCategory, model: UpdatePage, busy: Boolean) {
    val day = model.day
    val loading = busy || model.loading
    val scope = rememberCoroutineScope()
    val unlocked by shell.vm.unlocked.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(model.filter) }
    // 系统恢复的筛选也要同步给分类缓存，避免重新进入时沿用视频位置却展示全部作品。
    SideEffect { model.filter = filter }
    var first by remember(day?.date, filter) { mutableStateOf<String?>(null) }
    val selecting = first != null
    val preview = day?.previews?.get(filter)
    val rows = preview?.tracks.orEmpty()
    // 日期栏收起后第一可见项会发生变化。多选使用独立位置，退出时复原浏览列表。
    // 加载占位页与当天列表分开保存，避免首帧没有数据时覆盖滚动锚点。更新日改变时回顶。
    val browse = key(day?.date?.toEpochDay()) { rememberLazyListState(model.index, model.offset) }
    val list = if (!selecting) browse else remember(browse) {
        LazyListState(browse.firstVisibleItemIndex, browse.firstVisibleItemScrollOffset)
    }
    DisposableEffect(browse) {
        onDispose {
            if (day?.date == model.day?.date) {
                model.index = browse.firstVisibleItemIndex
                model.offset = browse.firstVisibleItemScrollOffset
            }
        }
    }
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    if (selecting) DisposableEffect(shell.ui) {
        shell.ui.selectingResources = true
        onDispose { shell.ui.selectingResources = false }
    }
    BackHandler(selecting && !shell.ui.expanded && shell.ui.detail == null && shell.ui.panel == null) { first = null }

    fun refresh() {
        if (!loading && !selecting) scope.launch { model.request(force = true) }
    }

    Column(Modifier.fillMaxSize().pageLight(PageLight.Listen, list).padding(horizontal = 16.dp)) {
        BrowseChrome(!selecting) { Header(category.directory, shell::back) }
        BatchFrame(shell, first, rows, unlocked, { first = null }) { selection ->
            RefreshArea(loading, ::refresh) {
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
                    item("date") {
                        // 恢复时必须首帧即可测量。零高度进场会让 LazyColumn 跳过日期并锚定首位作者。
                        if (!selecting) UpdateHeading(day?.date, filter) { filter = it }
                    }
                    model.error?.let { item("error") { RetryHint(it) } }
                    if (rows.isEmpty() && !loading && model.error == null) item("empty") {
                        Label(when (filter) {
                            1 -> "当天没有更新音频"
                            2 -> "当天没有更新视频"
                            else -> "暂无更新"
                        }, Modifier.padding(vertical = 20.dp))
                    }
                    preview?.groups?.forEach { (author, tracks, total) ->
                        item(author.path) {
                            UpdateAuthor(author, total.takeIf { it > tracks.size }, !selecting) { shell.folder(author) }
                        }
                        itemsIndexed(tracks, key = { _, entry -> entry.path }) { index, entry ->
                            TrackRow(entry, shell, rows, showAuthor = false, groupIndex = index, previewCount = tracks.size,
                                selection = selection, select = {
                                    if (!loading && !selecting) {
                                        if (entry.canSelect(unlocked)) first = entry.path
                                        else shell.ui.message(entry.restriction?.message() ?: "资源已失效")
                                    }
                                })
                        }
                    }
                    if (preview?.moreAuthors == true && !selecting) item("moreAuthors") {
                        MoonIconLabel({ shell.folder(MediaEntry(category.path, MediaType.FOLDER)) },
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("查看更多作者")
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 按北京时间解释相对日期，元旦前一天依然显示“昨天”。 */
internal fun updateDateLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> (if (date.year == today.year) "" else "${date.year}年") + "${date.monthValue}月${date.dayOfMonth}日"
}

/** 日期仅作说明。宽横屏把筛选并入标题行，日期始终放在行尾。 */
@Composable
private fun UpdateHeading(date: LocalDate?, filter: Int, select: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inline = isShortLandscape() && maxWidth >= 480.dp * LocalDensity.current.fontScale
        val picker: @Composable () -> Unit = {
            SegmentedPicker(listOf("全部", "音频", "视频"), filter, onSelect = select)
        }
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                NameText("最近更新", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                if (date != null) {
                    if (inline) picker()
                    Label(updateDateLabel(date, LocalDate.now(updateZone)), Modifier.padding(start = 12.dp))
                }
            }
            if (date != null && !inline) picker()
        }
    }
}

/** 作者入口按完整站点路径切到世界，保留听听的日期和滚动位置。 */
@Composable
private fun UpdateAuthor(author: MediaEntry, overflowCount: Int?, enabled: Boolean, open: () -> Unit) {
    val press = rememberPress(author.path)
    Row(Modifier.fillMaxWidth().pressClick(press, enabled, onClick = open).heightIn(min = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MoonArt(author, Modifier.size(36.dp).artworkPress(press, CircleShape), true)
        NameText(author.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (enabled && overflowCount != null) Label(overflowCount.toString())
        if (enabled) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
    }
}
