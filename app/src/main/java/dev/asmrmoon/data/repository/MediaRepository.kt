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
    suspend fun browse(path: String, query: String, page: Int, kind: SearchKind = SearchKind.ALL): Page {
        val request = ListRequest(path, page)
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
        // The server counts documents and covers too, even when we hide them.
        val limit = if (searching) search.per_page else request.per_page
        return Page(items, rows.isNotEmpty() && page * limit < result.total)
    }
}
