package dev.asmrmoon.ui.library

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.data.repository.CatalogRepository
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import kotlinx.coroutines.CancellationException

/** 无名标签仍可通过编号定位，路由的最后一段也不能留空。 */
private val SiteLabel.title get() = name?.takeIf(String::isNotBlank) ?: "标签 $id"

/** 直接进入作品只压入结果页，经过全集则保留全集条目。名称可能含有斜杠和井号，按段编码一次。 */
internal fun Shell.tags(label: SiteLabel? = null) {
    val route = if (label == null) "tags" else "tag/${label.id}/${Uri.encode(label.title)}"
    nav.navigate(route) { launchSingleTop = true }
}

/** 根目录标签区、标签全集和单个标签的结果各自保留一份显示快照。 */
internal data class TagPage(
    val labels: List<SiteLabel> = emptyList(),
    val rows: List<MediaEntry> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

/** 快照只属于当前导航条目和账号。恢复时首帧即可测量原列表，避免空内容把滚动位置压回开头。 */
private class TagViewModel : ViewModel() {
    private var owner by mutableStateOf<String?>(null)
    private var page by mutableStateOf(TagPage())

    /** 身份变化的首帧不展示旧账号的标签作品。 */
    fun current(user: String?) = if (owner == user) page else TagPage()

    /** 重新进入时由目录仓库判断缓存有效期。刷新失败沿用原列表，离开页面取消本次读取。 */
    suspend fun read(catalog: CatalogRepository, user: String?, id: Long?, force: Boolean) {
        val previous = current(user)
        owner = user
        page = previous.copy(loading = force || previous.loading || previous.error != null, error = null)
        try {
            page = if (id == null) TagPage(labels = catalog.labels(force).distinctBy { it.id }, loading = false)
            else TagPage(rows = catalog.tagged(id, force).distinctBy { it.path }, loading = false)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            page = previous.copy(loading = false, error = describe(e))
        }
    }
}

/** 账号尚未恢复时暂缓请求。以编号而非每次重建的 DTO 作为查询条件。 */
@Composable
internal fun tagPage(shell: Shell, id: Long?, refresh: Int): TagPage {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val busy by shell.vm.account.authBusy.collectAsStateWithLifecycle()
    val model = viewModel<TagViewModel> { TagViewModel() }
    LaunchedEffect(model, user, id, busy, refresh) {
        if (!busy) model.read(shell.vm.catalog, user, id, refresh > 0)
    }
    return model.current(user)
}

/** 两种标签页复用普通二级页。先由资源入口校验访问权限，取消、校验失败和收起播放均留在结果页。 */
@Composable
internal fun LibraryPanel(shell: Shell, label: SiteLabel? = null) {
    var refresh by remember { mutableIntStateOf(0) }
    val page = tagPage(shell, label?.id, refresh)
    val owner by shell.vm.account.username.collectAsStateWithLifecycle()
    val unlocked by shell.vm.unlocked.collectAsStateWithLifecycle()
    var first by remember(owner, label?.id) { mutableStateOf<String?>(null) }
    val selecting = first != null
    SelectionMode(shell, selecting) { first = null }
    val list = selectionList(androidx.compose.foundation.lazy.rememberLazyListState(), selecting)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        BrowseChrome(!selecting) { Header(label?.title ?: "标签", shell::back) }
        BatchFrame(shell, first, page.rows, unlocked, { first = null }) { selection ->
            RefreshArea(page.loading, { if (!selecting) refresh++ }) {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), state = list) {
                    page.error?.let { item { RetryHint(it) } }
                    if (page.labels.isEmpty() && page.rows.isEmpty() && !page.loading && page.error == null) {
                        item { Text(if (label == null) "站点暂无可用标签" else "此标签下暂无作品") }
                    }
                    items(page.labels, key = { it.id }) { tag ->
                        TextButton({ shell.tags(tag) }) { NameText(tag.title) }
                    }
                    items(page.rows, key = { it.path }) { row ->
                        val open = {
                            if (row.kind == MediaType.FOLDER) shell.folder(row) else shell.start(row, page.rows)
                        }
                        Row(Modifier.fillMaxWidth().resourceTarget(row.path, selection, {
                            shell.access(row) { first = row.path }
                        }, open).heightIn(min = ResourceListStyle.rowHeight), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                            // 标签结果沿用完整文件名与原路径，视频只复用现有封面，避免额外请求播放地址。
                            ResourceArt(row, round = row.kind == MediaType.FOLDER && authorOf(row)?.path == row.path,
                                cachedOnly = true)
                            Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                                ResourceTitle(row.name, previewOnHold = selection != null)
                                val sec = shell.vm.library.resumeAt(row.path) / 1000
                                ResourceLabel(if (sec > 0) "续播 · ${sec / 60}分${sec % 60}秒" else row.path.substringBeforeLast('/'),
                                    color = MaterialTheme.colorScheme.secondary)
                            }
                            selection?.Mark(row.path, Modifier.padding(12.dp))
                        }
                    }
                }
            }
        }
    }
}
