package dev.asmrmoon.data.cache

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.imageLoader
import dev.asmrmoon.model.MediaEntry
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 键中不含原文件名或授权地址。重新定位或文档内容改变时不复用上一版封面。 */
internal fun deviceCoverKey(item: MediaEntry) = "device-cover-v1:${item.path}:${item.device?.revision}"

/** 设备封面与其他图片共用 Coil 的磁盘预算。短期合并同一文件的提取，避免无封面文件反复解码。 */
@OptIn(ExperimentalCoilApi::class)
internal class DeviceCovers(private val context: Context) {
    private val recent = MemoryCache<String, ByteArray?>(96, 2 * 1024 * 1024) { it?.size ?: 1 }
    @Volatile private var generation = 0L

    /** 与设置页的磁盘清理配对，清理前开始的旧提取不能回填。 */
    @Synchronized fun clearMemory() {
        generation++
        recent.clear()
    }

    /** 仅对压缩后的缩略图做磁盘缓存。缓存不可用时仍可直接显示。 */
    suspend fun load(key: String, extract: suspend () -> ByteArray?): ByteArray? {
        val epoch = generation
        return recent.load(key, 5 * MINUTE, false) fetch@{
            val disk = context.imageLoader.diskCache
            if (disk != null) try {
                disk.openSnapshot(key)?.use { snapshot ->
                    return@fetch disk.fileSystem.read(snapshot.data) { readByteArray() }
                }
            } catch (_: IOException) {
                // 缓存被系统回收时从原件重新生成。
            }
            val result = extract()
            currentCoroutineContext().ensureActive()
            if (disk != null && result != null) publish(disk, key, epoch, result)
            result
        }
    }

    /** 编辑提交和清除代次串行，避免半张图片被另一页面读到。 */
    @Synchronized private fun publish(disk: DiskCache, key: String, epoch: Long, bytes: ByteArray) {
        if (generation != epoch) return
        try {
            val editor = disk.openEditor(key) ?: return
            try {
                disk.fileSystem.write(editor.data) { write(bytes) }
                editor.commit()
            } catch (_: IOException) {
                runCatching { editor.abort() }
            }
        } catch (_: IOException) {
            // 磁盘空间不足也不影响已有的索引和播放。
        }
    }
}
