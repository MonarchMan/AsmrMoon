package dev.asmrmoon.ui.library

import android.net.Uri
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.ImportResult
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
