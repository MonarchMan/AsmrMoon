package dev.asmrmoon.ui.detail

import android.graphics.Bitmap
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.AttachmentRepository
import dev.asmrmoon.data.repository.attachmentBitmap
import dev.asmrmoon.domain.AttachmentKind
import dev.asmrmoon.domain.attachmentKind
import dev.asmrmoon.domain.attachmentText
import dev.asmrmoon.domain.textSections
import dev.asmrmoon.playback.ExternalSubtitles
import dev.asmrmoon.playback.PlaybackState
import dev.asmrmoon.playback.parseSubtitles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 预览只在页面内持有，关闭即释放；字幕在详情与全屏切换时随同一个播放会话保留。 */
internal sealed interface Preview {
    class Picture(val bitmap: Bitmap) : Preview
    class Document(val sections: List<String>) : Preview
}

/** 由 MoonViewModel 管理当前字幕。会话切换时清理内存，旧请求不能覆盖新视频或新账号。 */
internal class AttachmentState(private val app: MoonApp, private val playback: StateFlow<PlaybackState>, scope: CoroutineScope) {
    private val repository = AttachmentRepository(app)
    private val selected = MutableStateFlow<ExternalSubtitles?>(null)
    val subtitles = selected.asStateFlow()
    init {
        scope.launch {
            combine(playback.map { it.path }.distinctUntilChanged(), app.account.username) { path, owner -> path to owner }
                .collect { clear() }
        }
    }

    /** 当前目录附件与视频同名字幕共用分页，后者只从有效的站点视频路径进入。 */
    suspend fun list(parent: String, video: String?, page: Int, owner: String?) =
        repository.list(parent, video, page, owner)

    /** 长文分段排版，避免单行超长 JSON 或大量空行造成主线程测量卡顿。 */
    suspend fun preview(path: String, local: Boolean, owner: String?): Preview {
        val bytes = repository.bytes(path, local, owner)
        return withContext(Dispatchers.Default) {
            if (attachmentKind(path) == AttachmentKind.IMAGE) Preview.Picture(attachmentBitmap(bytes))
            else Preview.Document(textSections(attachmentText(bytes)))
        }
    }

    /** 仅成功后替换现有字幕，取消或失败保留旧选择。 */
    suspend fun choose(video: String, path: String, local: Boolean, owner: String?) {
        check(playback.value.path == video)
        val bytes = repository.bytes(path, local, owner, video)
        val track = withContext(Dispatchers.Default) { parseSubtitles(video, path, bytes) }
        check(playback.value.path == video && app.account.username.value == owner)
        selected.value = track
    }

    /** 关闭字幕时释放整条时间轴。 */
    fun clear() { selected.value = null }
}
