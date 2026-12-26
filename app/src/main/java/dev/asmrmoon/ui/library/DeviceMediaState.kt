package dev.asmrmoon.ui.library

import android.net.Uri
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.ImportResult
import dev.asmrmoon.data.repository.DeviceRelinkIssue
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.domain.DeviceDirectory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 跨页面共享一份按稳定标识查找的本机索引，首帧加载和空库分别表示。 */
internal class DeviceMediaState(app: MoonApp, private val scope: CoroutineScope, private val removed: (Set<String>) -> Unit) {
    private val repository = app.deviceMedia
    val index = app.deviceIndex
    val folders = repository.folders.map { rows ->
        rows.map { DeviceDirectory(it.id, it.parentId, it.name, it.treeUri != null, it.unavailable) }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)
    val busy = MutableStateFlow(false)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** 文件选择器取消时不弹提示。离开页面后本次导入仍由 ViewModel 持有。 */
    fun importFiles(uris: List<Uri>) {
        if (uris.isNotEmpty()) operation { repository.importFiles(uris).summary() }
    }

    /** 文件夹选择仅授权这一棵目录树，原有单文件引用按文档身份合并。 */
    fun addFolder(uri: Uri?) {
        if (uri != null) operation { repository.addFolder(uri).summary() }
    }

    /** 同一文档可能拥有单文件和目录授权，刷新一次对照整个媒体库，避免只更新半个来源。 */
    fun refresh() = operation {
        val result = repository.refresh()
        listOfNotNull(
            "新增 ${result.added} 项".takeIf { result.added > 0 },
            "更新 ${result.updated} 项".takeIf { result.updated > 0 },
            "${result.unavailable} 项不可用".takeIf { result.unavailable > 0 },
            "${result.failed} 处读取失败，请检查授权".takeIf { result.failed > 0 },
        ).joinToString("，").ifEmpty { "本地媒体已是最新" }
    }

    /** 用户确认新位置后沿用原标识，原有播放进度和歌单顺序无需重写。 */
    fun relink(id: String, uri: Uri) = operation {
        repository.relink(id, uri)
        "已重新定位，播放进度已保留"
    }

    /** 只在仓库确认移除后清理播放会话，保留同一文件的其他有效来源。 */
    fun remove(item: MediaEntry) = operation {
        val ids = if (item.kind == MediaType.FOLDER) repository.removeFolder(item.path)
            else repository.removeFile(item.path)
        if (ids.isNotEmpty()) removed(ids)
        "已移除，原文件已保留"
    }

    /** 避免重复进度条和同一份授权上的并行编辑。 */
    private fun operation(action: suspend () -> String) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                messages.emit(action())
            } catch (issue: DeviceRelinkIssue) {
                messages.emit(issue.message ?: "无法重新定位文件")
            } catch (_: Exception) {
                ensureActive()
                messages.emit("操作失败，请检查文件和读取权限")
            } finally { busy.value = false }
        }
    }
}

/** 混合选择时分别报告成功、重复与未能读取的条数。 */
private fun ImportResult.summary() = listOfNotNull(
    "已导入 $added 项".takeIf { added > 0 },
    "$skipped 项已收录".takeIf { skipped > 0 },
    "$failed 项无法导入".takeIf { failed > 0 },
).joinToString("，").ifEmpty { "没有可导入的音视频" }
