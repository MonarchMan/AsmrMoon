package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.MemoryCache
import dev.asmrmoon.data.cache.Timed
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.util.classify

internal class CatalogRepository(private val account: AccountRepository) {
    private val labelCache = MemoryCache<Unit, List<SiteLabel>>(1)
    private val files = MemoryCache<String, RemoteFile>(24)
    suspend fun labels(force: Boolean = false): List<SiteLabel> {
        if (!force) labelCache.get(Unit)?.takeIf { it.fresh(30 * MINUTE) }?.let { return it.value }
        return account.api.labels().checked().content.orEmpty().also { labelCache.put(Unit, Timed(it)) }
    }
    suspend fun authors() = account.api.authors().let {
        if (it.code != 200) throw SiteError(it.code)
        it.data.orEmpty()
    }
    suspend fun tagged(id: Long) = account.api.tagged(id).let {
        if (it.code != 200) throw SiteError(it.code)
        it.data.orEmpty().mapNotNull { row ->
            val path = row.path ?: return@mapNotNull null
            val kind = classify(path, row.is_dir || row.type == 1) ?: return@mapNotNull null
            MediaEntry(path, kind, row.thumb, row.modified)
        }
    }

    suspend fun details(path: String, force: Boolean = false): RemoteFile {
        val owner = account.username.value
        if (!force) files.get(path)?.takeIf { it.fresh(30 * MINUTE) }?.let { return it.value }
        val file = account.api.get(FileRequest(path)).checked().copy(rawUrl = null, sign = null)
        if (owner == account.username.value) files.put(path, Timed(file))
        return file
    }

    suspend fun artwork() = account.api.settings().checked()

    fun clear() {
        labelCache.clear()
        files.clear()
    }
}
