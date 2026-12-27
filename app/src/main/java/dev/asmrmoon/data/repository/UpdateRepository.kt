package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.*
import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.domain.*
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.SearchKind
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.*

internal const val UPDATE_TTL = 30 * MINUTE

/** 每个分类只缓存最近有效更新日。非路径键不会与世界的真实目录碰撞。 */
internal class UpdateRepository(
    private val account: AccountRepository,
    private val media: MediaRepository,
    private val cache: ResourceCache,
    private val frames: VideoFrameCache,
) {
    val generation get() = cache.generation

    /** 单次检查固定账号和缓存代次。登录、退出、清缓存后，旧请求不能写入或展示。 */
    inner class Check(val category: UpdateCategory, private val user: String?) {
        val epoch = generation
        private fun verify() {
            if (user != account.username.value || epoch != generation) throw CancellationException("资源身份已改变")
        }

        /** 缓存读取异常可回到在线查询，协程取消必须向上传递。 */
        private suspend fun cached(key: String): Timed<DirectorySnapshot>? = try {
            cache.read(user, key, "", SearchKind.ALL)
        } catch (_: Exception) { currentCoroutineContext().ensureActive(); null }

        private suspend fun save(key: String, data: Timed<DirectorySnapshot>) {
            verify()
            try { cache.write(user, key, "", SearchKind.ALL, data, epoch) }
            catch (_: Exception) { currentCoroutineContext().ensureActive() }
        }

        private val key = "updates:1:${category.name}:latest"

        /** 复用原有最新页快照，忽略旧版的往期分页字段。 */
        suspend fun snapshot(): Timed<UpdateDay>? = withContext(Dispatchers.IO) {
            val hit = cached(key) ?: return@withContext null
            verify()
            Timed(cachedUpdateDay(hit.value.entries), hit.saved)
        }

        /** 1、找出最近有效更新。2、三个筛选的预览全部确定后才替换快照。 */
        suspend fun load(force: Boolean): Timed<UpdateDay> = withContext(Dispatchers.IO) {
            val result = findUpdateDay(category, LocalDate.now(updateZone)) { path ->
                verify()
                if (account.access.protected(path)) emptyList() else try {
                    directory(path, force)
                } catch (e: PasswordRequired) {
                    if (path == category.path) throw e else emptyList()
                } catch (e: SiteError) {
                    if (path == category.path || e.status != 403) throw e else emptyList()
                }
            }
            verify()
            frames.observe(result.previews[2].tracks, user) { account.username.value }
            val page = Timed(result)
            save(key, Timed(DirectorySnapshot(result.rows, 1, false), page.saved))
            verify()
            page
        }

        /** 分类和作者均按原始分页读完。独立页长不影响世界的下一页编号。 */
        private suspend fun directory(path: String, force: Boolean): List<MediaEntry> {
            // 只复用整目录的快照，部分分页无法确定当天是否还有更多作品。
            if (!force) cached(path)?.takeIf { it.fresh(UPDATE_TTL) && !it.value.hasMore }
                ?.let { return it.value.entries }
            val rows = linkedMapOf<String, MediaEntry>()
            var page = 0
            do {
                verify()
                val response = media.browse(path, "", ++page, directoryPageSize = 500)
                for (item in response.entries) rows[item.path] = item
                if (response.hasMore && page >= 100) throw IOException("目录分页异常")
            } while (response.hasMore)
            if (account.access.protected(path)) return emptyList()
            val items = rows.values.toList()
            save(path, Timed(DirectorySnapshot(items, page, false)))
            return items
        }
    }
}
