package dev.asmrmoon.ui.share

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.ShareInfo
import dev.asmrmoon.data.repository.PublicShareRepository
import dev.asmrmoon.data.repository.SharedEntry
import dev.asmrmoon.data.repository.SharedPage
import dev.asmrmoon.data.repository.SharedPreview
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import retrofit2.HttpException

/** 只在当前分享内保留已读列表和滚动位置，返回上级不再次请求。 */
internal class ShareDirectory(val entry: SharedEntry, first: SharedPage) {
    val scroll = LazyListState()
    var page by mutableStateOf(first)
}

/** 每个分享页面拥有独立的工作、票据与返回栈。所有操作由用户显式触发。 */
internal class ShareState(
    private val repository: PublicShareRepository, private val scope: CoroutineScope,
    private val playback: MutableStateFlow<SharedPreview?>,
) {
    private val stack = mutableStateListOf<ShareDirectory>()
    private var job: Job? = null
    private var active: SharedPreview? = null
    val directory get() = stack.lastOrNull()
    var info by mutableStateOf<ShareInfo?>(null)
        private set
    var passwordRequired by mutableStateOf(false)
        private set
    var selected by mutableStateOf<SharedEntry?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val canGoBack get() = playing || stack.size > 1 || (directory != null && selected != null)

    /** 1、先显示消耗次数提示，用户同意后才查询分享。未开放预览时停止。 */
    fun inspect() = launch {
        val detail = repository.inspect()
        info = detail
        when {
            detail.allow_preview != true -> error = "分享者未开放预览"
            (detail.access_limit ?: 0) > 0 && detail.remaining_accesses == 0L -> error = "分享次数已用完"
            detail.has_password == true -> passwordRequired = true
            else -> enter(repository.open())
        }
    }

    /** 2、密码仅随当前请求交给站点校验。 */
    fun unlock(password: String) = launch {
        repository.unlock(password)
        passwordRequired = false
        enter(repository.open())
    }

    private suspend fun enter(row: SharedEntry) {
        if (row.kind == MediaType.FOLDER) stack.add(ShareDirectory(row, repository.page(row.path, 1)))
        else selected = row
    }

    fun select(row: SharedEntry) = launch { enter(row) }

    /** 3、分页合并仅针对当前目录，失败时保留已读内容。 */
    fun more() {
        val current = directory ?: return
        val number = current.page.next ?: return
        launch {
            val page = repository.page(current.entry.path, number)
            current.page = SharedPage((current.page.rows + page.rows).distinctBy { it.path }, page.next)
        }
    }

    /** 4、确认后才将预览地址交给服务，不予缓存或转交其他应用。 */
    fun play() {
        val file = selected ?: return
        launch {
            val preview = repository.preview(file)
            active = preview
            playback.value = preview
            playing = true
        }
    }

    /** 5、取消未完成的点播，依次退出预览、文件和子目录。 */
    fun back() {
        job?.cancel()
        error = null
        when {
            playing -> stop()
            selected != null -> selected = null
            stack.size > 1 -> stack.removeAt(stack.lastIndex)
        }
    }

    private fun stop() {
        active?.let { playback.compareAndSet(it, null) }
        active = null
        playing = false
    }

    fun close() {
        job?.cancel()
        stop()
        repository.clear()
    }

    /** 6、重入时忽略重复操作。授权失效时清掉本会话列表，重新校验。 */
    private fun launch(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (e: Exception) {
                ensureActive()
                val code = (e as? SiteError)?.status ?: (e as? HttpException)?.code()
                error = when {
                    passwordRequired && code == 403 -> "分享密码不正确或不可用"
                    code == 401 || code == 403 -> {
                        stack.clear()
                        selected = null
                        repository.clear()
                        "分享权限不足或已过期，请重新打开"
                    }
                    code == 404 || code == 410 -> "分享已失效，或文件已移除"
                    code == 429 -> "请求过于频繁，请稍后再试"
                    else -> "无法读取分享，请检查网络后重试"
                }
            } finally {
                busy = false
            }
        }
    }
}
