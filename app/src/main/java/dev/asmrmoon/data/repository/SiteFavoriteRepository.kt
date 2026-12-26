package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.AddFavorite
import dev.asmrmoon.data.remote.dto.FavoritePaths
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.RemoveFavorite
import dev.asmrmoon.data.remote.dto.Reorder
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify

data class SavedPage(val entries: List<MediaEntry>, val next: Long?)

class SiteFavoriteRepository(private val api: AsmrMoonApi) {
    /** 收藏快照可能早于资源变动。只在打开时校验，网络失败和权限不足均不算失效。 */
    suspend fun inspectResource(entry: MediaEntry): MediaEntry {
        require(entry.path.startsWith('/'))
        val result = try { api.get(FileRequest(entry.path)) }
        catch (e: retrofit2.HttpException) {
            if (e.code() in listOf(404, 410)) return entry.copy(unavailable = true)
            throw e
        } catch (_: dev.asmrmoon.data.remote.PasswordRequired) {
            return entry.copy(restriction = dev.asmrmoon.model.Restriction("password"))
        }
        if (result.code == 404 || result.code == 410 || (result.code != 200 &&
                result.message.orEmpty().contains("object not found", ignoreCase = true))) return entry.copy(unavailable = true)
        val info = result.checked()
        return entry.copy(restriction = info.locked?.restriction(), unavailable = false,
            labels = info.label_list.names() ?: entry.labels, bytes = info.size.takeIf { it > 0 } ?: entry.bytes)
    }

    suspend fun move(rows: List<MediaEntry>, index: Int, target: Int): List<MediaEntry> {
        require(rows.all { it.path.startsWith('/') })
        val order = rows.toMutableList()
        val moved = order.removeAt(index)
        order.add(target, moved)
        val result = api.reorder(Reorder(moved.path, order.getOrNull(target - 1)?.path.orEmpty(),
            order.getOrNull(target + 1)?.path.orEmpty()))
        if (result.code != 200) throw SiteError(result.code)
        return order
    }

    suspend fun page(cursor: Long, author: String? = null): SavedPage {
        val page = api.favorites(cursor, author = author).checked()
        val rows = page.content.orEmpty()
        val entries = rows.mapNotNull { row ->
            val path = row.path?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
            val kind = classify(path, row.is_dir || row.type == 1) ?: return@mapNotNull null
            MediaEntry(path, kind, row.thumb, row.modified, row.locked?.restriction(), row.label_list.names(), row.size?.takeIf { it > 0 })
        }
        val next = rows.lastOrNull()?.id?.takeIf { page.has_more && it != cursor && it > 0 }
        return SavedPage(entries.distinctBy { it.path }, next)
    }

    /** 一次检查一组可见路径，站点仅返回已收藏的路径。 */
    suspend fun savedPaths(paths: List<String>): Set<String> {
        val site = paths.filter { it.startsWith('/') }
        if (site.isEmpty()) return emptySet()
        return api.status(FavoritePaths(site)).checked().favorited.orEmpty().toSet()
    }
    suspend fun contains(path: String) = path in savedPaths(listOf(path))

    suspend fun change(item: MediaEntry, add: Boolean, stillOwner: () -> Boolean = { true }) {
        require(item.path.startsWith('/'))
        val response = if (add) {
            val file = api.get(FileRequest(item.path)).checked()
            // 批量操作获取文件元数据期间可能已切换账号，必须在发出写请求前再核对。
            if (!stillOwner()) throw SiteError(401)
            val type = when (item.kind) {
                MediaType.FOLDER -> 1
                MediaType.VIDEO, MediaType.HLS -> 2
                MediaType.AUDIO -> 3
            }
            api.add(AddFavorite(item.path, item.name, file.size, type, type == 1,
                file.sign.orEmpty(), file.thumb ?: item.thumbnail.orEmpty()))
        } else api.remove(RemoveFavorite(item.path))
        if (response.code != 200) throw SiteError(response.code)
    }
}
