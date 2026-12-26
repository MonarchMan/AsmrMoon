package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.Offline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicBoolean

/** 一个媒体源独占一次选择。固定版本直到媒体源释放，清单读完或 Range 重开都不改变来源。 */
internal class OfflineLease(
    private val scope: CoroutineScope,
    private val gate: Mutex,
    private val acquire: suspend (String) -> Offline?,
    private val release: suspend (Offline) -> Unit,
    private val verify: suspend (Offline) -> Boolean = { true },
) : Closeable {
    private val closed = AtomicBoolean()
    private val reading = Mutex()
    private var selected: String? = null
    private var file: Offline? = null
    private var available: Boolean? = null

    /** 查索引与登记引用共享发布锁。首次未命中也固定在线来源，避免下载刚完成时混用两版字节。 */
    suspend fun find(path: String): Offline? = reading.withLock {
        if (closed.get() || selected != null && path != selected) throw InterruptedIOException()
        if (selected == null) gate.withLock {
            if (closed.get()) throw InterruptedIOException()
            file = acquire(path)
            selected = path
        }
        // 校验只占用当前媒体源，不持有下载锁。Range 重开与预读共用本次结果。
        if (available == null) available = file?.let { verify(it) } ?: false
        if (closed.get()) throw InterruptedIOException()
        file.takeIf { available == true }
    }

    /** Media3 释放线程不等待磁盘。即使查询尚未完成，锁内也能准确归还一次引用。 */
    override fun close() {
        if (closed.compareAndSet(false, true)) scope.launch {
            gate.withLock { file?.let { release(it) } }
        }
    }
}

/** 仅在下载发布锁内使用。相同逻辑路径的旧版和新版按物理地址分别计数。 */
internal class OfflineVersions {
    private class Version(val row: Offline, var count: Int = 0, var retired: Boolean = false)
    private val versions = mutableMapOf<String, Version>()

    fun acquire(row: Offline) {
        versions.getOrPut(row.uri) { Version(row) }.count++
    }

    /** 返回 true 时由最后一个读者回收，当前发布流程不得清理。 */
    fun retire(row: Offline): Boolean {
        val version = versions[row.uri] ?: return false
        version.retired = true
        return true
    }

    fun release(row: Offline): Boolean {
        val version = versions[row.uri] ?: return false
        if (--version.count > 0) return false
        versions.remove(row.uri)
        return version.retired
    }

    fun inUse() = versions.values.map { it.row }
}
