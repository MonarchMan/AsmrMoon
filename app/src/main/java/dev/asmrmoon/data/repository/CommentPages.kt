package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.model.CommentOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 一份页面票据内的评论分页。仅在查找和交接请求时加锁，不同楼层可以同时访问站点。 */
internal class CommentPages {
    /** 回复接口的排序固定，切换顶层排序不重复获取同一页回复。 */
    private data class Key(val parent: Long?, val cursor: String?, val order: CommentOrder?)

    // 分页需要按父楼同时移除全部游标。保留最近读取的 12 页，和进行中的请求共用一把锁。
    private val saved = LinkedHashMap<Key, Timed<CommentPage>>(16, .75f, true)
    private val pending = mutableMapOf<Key, CompletableDeferred<CommentPage>>()

    /** 同页请求共享一次结果。发起方取消时，由仍在等待的调用方接替，网络错误则交给界面重试。 */
    suspend fun load(
        parent: Long?,
        cursor: String?,
        order: CommentOrder,
        force: Boolean,
        fetch: suspend () -> CommentPage,
    ): CommentPage {
        val key = Key(parent, cursor, order.takeIf { parent == null })
        while (true) {
            currentCoroutineContext().ensureActive()
            // 1、先加入正在进行的刷新，避免同时读到旧快照和新快照。
            var owner = false
            val request = synchronized(this) {
                pending[key] ?: run {
                    if (!force) saved[key]?.takeIf { it.fresh(2 * MINUTE) }?.let { return it.value }
                    owner = true
                    CompletableDeferred<CommentPage>().also { pending[key] = it }
                }
            }
            if (!owner) {
                try {
                    return request.await()
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            // 2、只接纳仍属于本次请求的响应。清理后同键可能已有新请求，不能覆盖或移除它。
            try {
                val result = fetch()
                currentCoroutineContext().ensureActive()
                synchronized(this) {
                    if (pending[key] === request) {
                        pending.remove(key)
                        saved[key] = Timed(result)
                        if (saved.size > 12) saved.remove(saved.keys.first())
                    }
                }
                request.complete(result)
                return result
            } catch (error: Throwable) {
                synchronized(this) { if (pending[key] === request) pending.remove(key) }
                request.completeExceptionally(error)
                throw error
            }
        }
    }

    /** 主列表含回复预览和计数，所有排序均失效。楼内只清除涉及变更的父楼，迟到的旧页不可回填。 */
    @Synchronized fun invalidate(parents: Set<Long>) {
        fun affected(key: Key) = key.parent == null || key.parent in parents
        pending.keys.removeAll(::affected)
        saved.keys.removeAll(::affected)
    }

    /** 屏蔽操作影响整页的可见性，所有楼层均须重读。 */
    @Synchronized fun clear() {
        pending.clear()
        saved.clear()
    }
}
