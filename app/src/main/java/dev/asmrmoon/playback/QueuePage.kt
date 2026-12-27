package dev.asmrmoon.playback

import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.cache.directoryLifetime
import dev.asmrmoon.data.repository.SiteFavoriteRepository
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.orderDirectory
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.SearchKind
import okio.ByteString.Companion.encodeUtf8

/** 只保存后续请求所需的来源条件，账号指纹用来阻止旧队列以新身份续页。 */
internal data class QueuePage(
    val cursor: Long, val filter: Int, val path: String = "/", val query: String = "",
    val kind: SearchKind = SearchKind.ALL, val favorites: Boolean = false, val author: String? = null,
    val folders: List<String>? = null, val owner: String = "",
    val sort: DirectoryOrder = DirectoryOrder.ORIGINAL, val descending: Boolean = false, val transient: Boolean = false,
) {
    fun matches(user: String?) = owner == identity(user)

    /** 1、从原来源加载一页元数据。收藏按同层归组，目录和搜索沿用已选类型，不递归打开文件夹。 */
    suspend fun load(app: MoonApp): Pair<List<String>, QueuePage?> {
        val user = app.account.username.value
        check(matches(user))
        val (rows, next) = if (favorites) {
            val result = SiteFavoriteRepository(app.account.api).page(cursor, author)
            val groups = folders?.let { paths ->
                (paths + result.entries.filter { it.kind == MediaType.FOLDER }.map { it.path }).distinct()
            }
            val displayed = if (groups == null) result.entries else
                ResourceHierarchy(groups.map { MediaEntry(it, MediaType.FOLDER) } + result.entries)
                    .childrenOf(path.takeUnless { it == "/" })
            displayed to result.next?.takeUnless { it == cursor }?.let { copy(cursor = it, folders = groups) }
        } else {
            // 用户可能在听歌期间滚动了列表。优先复用同一账号、同条件下已取得的更新分页。
            val cached = if (app.account.access.protected(path)) null else try {
                app.resourcesCache.read(user, path, query, kind)?.takeIf {
                    it.fresh(directoryLifetime(path, query)) && it.value.page >= cursor
                }?.value
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            }
            if (cached != null) cached.entries to if (cached.hasMore) copy(cursor = cached.page + 1L) else null
            else {
                check(matches(app.account.username.value))
                val page = app.media.browse(path, query, cursor.toInt(), kind)
                page.entries to if (page.hasMore) copy(cursor = cursor + 1) else null
            }
        }
        // 2、受限资源仍由原页面发起解锁，不通过自动续页触发授权。
        val eligible = filterEntries(rows, filter).filter { it.restriction == null ||
            it.restriction.reason == "password" && it.path in app.account.access.unlocked.value }
        return queuePaths(orderDirectory(eligible, sort, descending)) to next
    }

    companion object {
        fun identity(user: String?) = (user?.let { "user/$it" } ?: "guest").encodeUtf8().sha256().hex()
    }
}
