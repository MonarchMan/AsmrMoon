package dev.asmrmoon.ui.community

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** 每次点击都是独立请求，重复定位同一评论也能再次高亮。 */
internal class LocateRequest(val id: Long)

/** 外部分享、消息和楼内称呼共用一次定位流程。失败只影响本条定位，不遮盖评论区。 */
internal class CommentLocator {
    private var request by mutableStateOf<LocateRequest?>(null)
    var highlight by mutableStateOf<LocateRequest?>(null)
    var issue by mutableStateOf<String?>(null)
    var last = 0L

    fun find(id: Long) {
        last = id
        issue = null
        highlight = null
        request = LocateRequest(id)
    }

    fun clear() {
        request = null
        highlight = null
        issue = null
    }

    /** 页面取数时保留定位意图。执行入口与进度提示使用同一个就绪条件。 */
    fun pending(state: CommentState): LocateRequest? =
        if (state.session != null && !state.loading) request else null

    /** 只允许发起本次定位的任务消费请求，同一编号的新点击也属于另一请求。 */
    fun finish(state: CommentState, completed: LocateRequest) {
        if (pending(state) === completed) request = null
    }
}

/** 等首批主楼落位再补齐祖先链。索引通过读取插入后的行列表计算，不能使用请求发出前的快照。 */
@Composable
internal fun LocateComment(locator: CommentLocator, state: CommentState, writable: Boolean,
    focusId: Long?, onContextClosed: () -> Unit, rows: () -> List<ThreadRow>) {
    // 外部请求到达即转成本页状态，消费后仍允许再次收到同一编号。
    LaunchedEffect(focusId) {
        if (focusId != null) {
            locator.find(focusId)
            onContextClosed()
        }
    }
    // 就绪后才创建定位任务。若在协程内重新决定是否启动，首屏恰好返回时旧任务也会开始定位。
    val request = locator.pending(state)
    LaunchedEffect(request) {
        if (request == null || locator.pending(state) !== request) return@LaunchedEffect
        locator.issue = null
        try {
            if (!state.locate(request.id)) return@LaunchedEffect
            withFrameNanos { }
            if (locator.pending(state) !== request) return@LaunchedEffect
            val index = rows().indexOfFirst { it.key == "post:${request.id}" }
            if (index < 0) throw SiteError(404)
            // 保留少量上文，长列表直接按稳定标识定位，不逐屏滚过全部兄弟评论。
            val list = state.scroll
            val room = (list.layoutInfo.viewportSize.height * .16f).toInt()
            val visible = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "post:${request.id}" }
            if (visible == null || visible.offset < 0 || visible.offset + visible.size > list.layoutInfo.viewportEndOffset) {
                list.scrollToItem(index + if (writable) 0 else 1, -room)
            }
            if (locator.pending(state) === request) locator.highlight = request
        } catch (e: Exception) {
            ensureActive()
            if (locator.pending(state) !== request) return@LaunchedEffect
            val code = (e as? SiteError)?.status ?: (e as? retrofit2.HttpException)?.code()
            locator.issue = if (code == 404) "原评论已删除或不可见" else describe(e)
        } finally {
            if (isActive) locator.finish(state, request)
        }
    }
    LaunchedEffect(locator.highlight) {
        if (locator.highlight != null) {
            delay(1500)
            locator.highlight = null
        }
    }
}

/** 高亮使用主题色浅底，颜色退去后保留回复自己的缩进和细线。 */
@Composable
internal fun Modifier.focusedComment(selected: Boolean): Modifier {
    val alpha by animateFloatAsState(if (selected) .17f else 0f, tween(if (selected) 130 else 330),
        label = "评论定位")
    val mark = if (selected) Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        stateDescription = "已定位评论"
    } else Modifier
    return then(mark).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha), RoundedCornerShape(12.dp))
}

/** 缺页定位用一个可撤销的补充楼，返回列表只移除临时楼。 */
@Composable
internal fun LocationHint(locator: CommentLocator, state: CommentState) {
    val issue = locator.issue
    when {
        locator.pending(state) != null -> LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
        issue != null -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(issue, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error, maxLines = 2)
            TextButton({ locator.find(locator.last) }) { Text("重试") }
            TextButton(locator::clear) { Text("忽略") }
        }
        state.pinned != null -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("定位到的讨论", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ locator.clear(); state.unpin() }) { Text("返回列表") }
        }
    }
}
