package dev.asmrmoon.ui.listen

import androidx.compose.runtime.*
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.repository.UPDATE_TTL
import dev.asmrmoon.data.repository.UpdateRepository
import dev.asmrmoon.domain.UpdateCategory
import dev.asmrmoon.domain.UpdateDay
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*

/** 每个分类独立保留最近一次成功的预览、类型筛选和列表位置。 */
internal class UpdatesState(private val repository: UpdateRepository) {
    private val pages = mutableStateMapOf<UpdateCategory, UpdatePage>()

    fun page(category: UpdateCategory, user: String?): UpdatePage {
        val existing = pages[category]
        if (existing != null && existing.user == user && existing.epoch == repository.generation) return existing
        return UpdatePage(user, repository.Check(category, user)).also { pages[category] = it }
    }

    fun clear() = pages.clear()
}

/** 调用协程由子页持有，离开后停止网络读取，已有日期、筛选和列表位置可恢复。 */
internal class UpdatePage(val user: String?, private val check: UpdateRepository.Check) {
    val epoch = check.epoch
    private var snapshot by mutableStateOf<Timed<UpdateDay>?>(null)
    val day get() = snapshot?.value
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var filter by mutableIntStateOf(0)
    var index = 0
    var offset = 0

    /** 1、进入先复用页面或磁盘快照。2、过期或下拉时重新查询，失败保留已有预览。 */
    suspend fun request(force: Boolean = false) {
        if (loading || !force && snapshot?.fresh(UPDATE_TTL) == true) return
        loading = true
        error = null
        try {
            if (!force && snapshot == null) {
                snapshot = check.snapshot()
                if (snapshot?.fresh(UPDATE_TTL) == true) return
            }
            val page = check.load(force)
            currentCoroutineContext().ensureActive()
            if (day?.date != page.value.date) {
                index = 0
                offset = 0
            }
            snapshot = page
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            error = describe(e)
        } finally { loading = false }
    }

}
