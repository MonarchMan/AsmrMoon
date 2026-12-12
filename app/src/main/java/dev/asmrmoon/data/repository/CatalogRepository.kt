package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.MINUTE
import dev.asmrmoon.data.cache.MemoryCache
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.data.remote.dto.names
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.util.classify

internal class CatalogRepository(private val account: AccountRepository) {
    private val labelCache = MemoryCache<String?, List<SiteLabel>>(2)
    private val tiers = MemoryCache<String, Map<Int, String>>(1)
    /** 游客同样可以查看门槛，名称查不到时 UI 仍展示等级数字。 */
    suspend fun tierNames() = tiers.load("tiers", 60 * MINUTE, false) {
        account.api.tiers().checked().mapNotNull { tier ->
            (tier.name_zh?.ifBlank { null } ?: tier.name_en)?.takeIf(String::isNotBlank)?.let { tier.level to it }
        }.toMap()
    }
    private val files = MemoryCache<Pair<String?, String>, RemoteFile>(24)
    private val tags = MemoryCache<Pair<String?, Long>, List<MediaEntry>>(12, budget = 2_000) { it.size }
    suspend fun labels(force: Boolean = false) = labelCache.load(account.username.value, 30 * MINUTE, force) {
        account.api.labels().checked().content.orEmpty()
    }
    suspend fun authors() = account.api.authors().let {
        if (it.code != 200) throw SiteError(it.code)
        it.data.orEmpty()
    }
    suspend fun tagged(id: Long, force: Boolean = false) = tags.load(account.username.value to id, 5 * MINUTE, force) {
        val response = account.api.tagged(id)
        if (response.code != 200) throw SiteError(response.code)
        response.data.orEmpty().mapNotNull { row ->
            val path = row.path ?: return@mapNotNull null
            val kind = classify(path, row.is_dir || row.type == 1) ?: return@mapNotNull null
            MediaEntry(path, kind, row.thumb, row.modified, row.locked?.restriction(), row.label_list.names(), row.size?.takeIf { it > 0 })
        }
    }

    /** 解锁后的资料不参与通用详情缓存，也不能复用解锁前的受限响应。 */
    suspend fun details(path: String, force: Boolean = false): RemoteFile {
        suspend fun read() = account.api.get(FileRequest(path)).checked().copy(rawUrl = null, sign = null)
        return if (account.access.protected(path)) read()
        else files.load(account.username.value to path, 30 * MINUTE, force) { read() }
    }

    suspend fun artwork() = account.api.settings().checked()

    fun clear() {
        tiers.clear()
        labelCache.clear()
        tags.clear()
        files.clear()
    }
}
