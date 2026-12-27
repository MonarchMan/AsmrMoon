package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.ListRequest
import dev.asmrmoon.data.remote.dto.SearchRequest
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.Page
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.util.childPath
import dev.asmrmoon.util.classify

class MediaRepository(private val api: AsmrMoonApi) {
    suspend fun browse(path: String, query: String, page: Int, kind: SearchKind = SearchKind.ALL,
        directoryPageSize: Int = 40): Page {
        val request = ListRequest(path, page, per_page = directoryPageSize)
        val search = SearchRequest(query.trim(), page, parent = path, scope = kind.scope)
        val searching = search.keywords.isNotEmpty()
        val result = if (searching) api.search(search).checked() else api.list(request).checked()
        val rows = result.content.orEmpty()
        val items = rows.mapNotNull { row ->
            val name = row.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (!safeDownloadName(name)) return@mapNotNull null
            val kind = classify(name, row.directory) ?: return@mapNotNull null
            val parent = if (searching) row.parent ?: return@mapNotNull null else path
            if (searching && path != "/" && parent != path && !parent.startsWith(path.trimEnd('/') + "/")) return@mapNotNull null
            if (!parent.startsWith("/") || parent.split('/').any { it == "." || it == ".." || '\\' in it }) return@mapNotNull null
            MediaEntry(childPath(parent, name), kind, row.thumb?.takeIf { it.startsWith("https://") }, row.modified,
                row.locked?.restriction(), row.label_list.names(), row.size?.takeIf { !row.directory && it > 0 })
        }
        // 站点可缩小请求的页长。分页基于原始条目，过滤掉整页封面时也要继续。
        val limit = result.per_page?.takeIf { it > 0 } ?: if (searching) search.per_page else request.per_page
        return Page(items, rows.isNotEmpty() && (result.has_more ?: (page.toLong() * limit < result.total)))
    }
}
