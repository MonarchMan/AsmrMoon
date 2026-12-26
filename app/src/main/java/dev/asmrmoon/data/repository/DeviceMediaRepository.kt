package dev.asmrmoon.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import androidx.room.withTransaction
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.newDeviceId
import dev.asmrmoon.util.classify
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 每个选择项计数一次。重复文档记为跳过，不支持的格式和不可读的文档记为失败。 */
internal data class ImportResult(val added: Int, val skipped: Int, val failed: Int)

/** 清单可引用任意地址，只允许直接播放的音视频。提供方返回通用 MIME 时才按扩展名判定。 */
internal fun deviceKind(name: String, mime: String?): MediaType? {
    if (name.isBlank() || name.any { it.isISOControl() }) return null
    val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val extension = name.substringAfterLast('.', "").lowercase()
    if (extension in setOf("m3u8", "m3u", "pls", "xspf", "mpd") ||
        "mpegurl" in type || "scpls" in type || "playlist" in type) return null
    return when {
        type.startsWith("audio/") -> MediaType.AUDIO
        type.startsWith("video/") -> MediaType.VIDEO
        type.isBlank() || type == "application/octet-stream" || type == "application/ogg" ||
            type == "application/mp4" -> classify(name, false)?.takeUnless { it == MediaType.HLS }
        else -> null
    }
}

/** 同一文档从另一入口加入时保留原有授权与位置。版本发生变化才撤销已缓存的媒体信息。 */
internal fun DeviceMedia.mergeDocument(incoming: DeviceMedia): DeviceMedia {
    require(authority == incoming.authority && documentId == incoming.documentId)
    val changed = unavailable || size != incoming.size || modified != incoming.modified || kind != incoming.kind
    val source = if (changed) incoming else this
    return source.copy(
        id = id, addedAt = addedAt, fileName = incoming.fileName,
        directUri = incoming.directUri ?: directUri, treeUri = incoming.treeUri ?: treeUri,
        folderId = incoming.folderId ?: folderId, unavailable = false,
        revision = if (changed) revision + 1 else revision,
    )
}

/** 页面和会话仅接收展示快照，不能从中获取、拼装或上传系统授权地址。 */
internal fun DeviceMedia.asEntry(): MediaEntry {
    val aspect = if (width != null && width > 0 && height != null && height > 0) width.toFloat() / height else null
    return MediaEntry(id, kind, modified = modified?.let { Instant.ofEpochMilli(it).toString() }, bytes = size,
        unavailable = unavailable,
        device = DeviceMetadata(fileName, title, artist, durationMs, aspect, folderId, revision, width, height))
}

/** 只持有用户选中的系统文档引用。所有授权与提供方调用都在后台、数据库事务之外进行。 */
internal class DeviceMediaRepository(context: Context, private val database: LibraryDatabase) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val dao = database.deviceMedia()
    private val gate = Mutex()

    val entries: Flow<List<MediaEntry>> = dao.observe().map { rows -> rows.map { it.asEntry() } }
        .flowOn(Dispatchers.IO)
    val folders: Flow<List<DeviceFolder>> = dao.observeFolders()

    /** 1、同步所有显式加入的目录。只用完整快照判断删除，重叠目录复用同一组文档标识。 */
    suspend fun refresh(): DeviceRefreshResult = withContext(Dispatchers.IO) {
        gate.withLock {
            val grants = readGrants()
            val before = DeviceTree(dao.folders(), dao.files())
            val refresh = DeviceRefresh(before)
            for (root in before.folders) {
                val uri = root.treeUri?.toUri() ?: continue
                currentCoroutineContext().ensureActive()
                try {
                    if (uri !in grants) throw SecurityException()
                    refresh.include(resolver.scanDeviceTree(uri, refresh.knownFolders()))
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    // 1.a、只将失去授权或已被删除的目录标记失效。加载中的提供方可以下次重试。
                    refresh.failedTree(root, unavailable = error is SecurityException || error is java.io.FileNotFoundException)
                }
            }
            // 2、单选文件独立校验。已有完整目录覆盖的文档不必再次打开。
            for (file in before.files) {
                val uri = file.directUri?.toUri() ?: continue
                if (refresh.covered(file)) continue
                currentCoroutineContext().ensureActive()
                try {
                    if (uri !in grants) throw SecurityException()
                    refresh.includeDirect(file.id, readFile(uri))
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    refresh.failedFile()
                }
            }
            // 3、仅提交新增、变化、失效和恢复的记录。查询和文件身份核验均已在事务外完成。
            val delta = refresh.changes(resolver::sameLocalFile)
            currentCoroutineContext().ensureActive()
            if (delta.folders.isNotEmpty() || delta.files.isNotEmpty()) database.withTransaction {
                if (delta.folders.isNotEmpty()) dao.saveFolders(delta.folders)
                saveChanges(delta.files)
            }
            delta.result
        }
    }

    /** 仅允许将失效记录指向同类型的新文档。旧标识保留，避免丢失歌单、收藏和断点。 */
    suspend fun relink(id: String, uri: Uri): Unit = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = dao.find(id) ?: throw DeviceRelinkIssue("该记录已移除")
            val item = readFile(uri)
            val duplicate = dao.byDocument(item.authority, item.documentId)?.let { it.id != id } == true ||
                dao.byDirectUri(uri.toString())?.let { it.id != id } == true ||
                item.size?.let { size ->
                    dao.candidates(item.fileName, size, item.authority).any {
                        it.id != id && resolver.sameLocalFile(it, item)
                    }
                } == true
            val next = previous.relinked(item, duplicate)
            withReadGrant(uri, readGrants().toMutableSet()) {
                dao.save(next)
                // 仅释放已替换的单选授权。旧目录的授权仍由目录索引持有。
                previous.directUri?.takeIf { it != next.directUri }?.let { releaseReadGrant(it.toUri()) }
            }
        }
    }

    /** 1、完整读取授权树，再以一次数据库提交发布目录和所有文件。相同文档沿用原播放标识。 */
    suspend fun addFolder(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        gate.withLock {
            val tree = resolver.scanDeviceTree(uri, dao.folders())
            val files = dao.files()
            val byDocument = files.associateBy { it.authority to it.documentId }
            val direct = files.filter { it.treeUri == null }.groupBy { it.fileName to it.size }
            val changes = mutableListOf<DeviceMedia>()
            val claimed = hashSetOf<String>()
            var added = 0
            for (item in tree.files) {
                currentCoroutineContext().ensureActive()
                // 1.a、跨提供方时凭真实文件身份合并，保留单选授权供以后移除目录时恢复。
                val old = byDocument[item.authority to item.documentId]
                    ?: direct[item.fileName to item.size]?.firstOrNull {
                        it.id !in claimed && resolver.sameLocalFile(it, item)
                    }
                if (old == null) added++ else claimed.add(old.id)
                val merged = old?.copy(authority = item.authority, documentId = item.documentId)
                    ?.mergeDocument(item) ?: item
                if (merged != old) changes += merged
            }
            // 1.b、解析提供方和授予权限在事务外完成。媒体信息读取与文件夹归组可能并发。
            withReadGrant(uri, readGrants().toMutableSet()) {
                database.withTransaction {
                    dao.saveFolders(tree.folders)
                    saveChanges(changes)
                }
            }
            ImportResult(added, tree.files.size - added, 0)
        }
    }

    /** 2、移除单个文件的索引，授权目录继续保留。只返回确实移除的 ID 供播放队列同步。 */
    suspend fun removeFile(id: String): Set<String> = withContext(Dispatchers.IO) {
        gate.withLock {
            val file = dao.find(id) ?: return@withLock emptySet()
            withContext(NonCancellable) {
                dao.removeFiles(listOf(file))
                file.directUri?.let { releaseReadGrant(it.toUri()) }
            }
            setOf(id)
        }
    }

    /** 3、移除文件夹仅撤销该目录的授权。保留单选项、独立子树及仍被上级目录覆盖的文件。 */
    suspend fun removeFolder(id: String): Set<String> = withContext(Dispatchers.IO) {
        gate.withLock {
            val removed = dao.folder(id)?.treeUri ?: return@withLock emptySet()
            val all = dao.folders()
            val keep = retainedFolders(all, id)
            val owners = keep.entries.associate { it.key.id to it.value }
            val changes = mutableListOf<DeviceMedia>()
            val deleted = mutableListOf<DeviceMedia>()
            for (file in dao.files()) {
                val folder = file.folderId ?: continue
                val tree = owners[folder]
                when {
                    tree != null -> if (file.treeUri != tree) changes += file.copy(treeUri = tree)
                    file.directUri == null -> deleted += file
                    else -> {
                        val uri = file.directUri.toUri()
                        changes += file.copy(authority = requireNotNull(uri.authority),
                            documentId = DocumentsContract.getDocumentId(uri), folderId = null, treeUri = null)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                database.withTransaction {
                    dao.removeFiles(deleted)
                    dao.removeFolders(all.filterNot { it.id in owners })
                    dao.saveFolders(keep.keys.toList())
                    saveChanges(changes)
                }
                releaseReadGrant(removed.toUri())
            }
            deleted.mapTo(hashSetOf()) { it.id }
        }
    }

    /** 在事务内保留相同版本、扫描过程中刚刚提取完的媒体信息。 */
    private suspend fun saveChanges(changes: List<DeviceMedia>) {
        if (changes.isEmpty()) return
        val latest = dao.files().associateBy { it.id }
        dao.saveFiles(changes.map { row ->
            val old = latest[row.id]
            if (old != null && old.revision == row.revision && old.metadataRead && !row.metadataRead) {
                row.copy(metadataRead = true, title = old.title, artist = old.artist, durationMs = old.durationMs,
                    width = old.width, height = old.height)
            } else row
        })
    }

    /** 每个文档单独提交，中途取消不会丢失已导入的记录，也不让一个损坏文件阻断整批。 */
    suspend fun importFiles(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        gate.withLock {
            var added = 0
            var skipped = 0
            var failed = 0
            val grants = readGrants().toMutableSet()
            for (uri in uris) {
                currentCoroutineContext().ensureActive()
                try {
                    // 1、先验证类型、读取能力和文档身份。相同文件名并不意味着是同一个文件。
                    val item = readFile(uri)
                    val previous = dao.byDocument(item.authority, item.documentId) ?: dao.byDirectUri(uri.toString())
                        ?: item.size?.let { size ->
                            dao.candidates(item.fileName, size, item.authority)
                                .firstOrNull { resolver.sameLocalFile(it, item) }
                        }
                    val merged = when {
                        previous == null -> item
                        previous.authority != item.authority && previous.treeUri != null ->
                            previous.mergeDocument(item.copy(authority = previous.authority, documentId = previous.documentId))
                        else -> previous.copy(authority = item.authority, documentId = item.documentId).mergeDocument(item)
                    }
                    // 2、仅在确认可读后申请持久授权。授权与索引间不留取消窗口。
                    withReadGrant(uri, grants) {
                        if (merged != previous) dao.save(merged)
                        previous?.directUri?.takeIf { it != merged.directUri }?.toUri()?.let {
                            releaseReadGrant(it)
                            grants.remove(it)
                        }
                    }
                    if (previous == null) added++ else skipped++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 3、提供方异常可能包含原地址或文件名，对外仅报告失败数量。
                    failed++
                }
            }
            ImportResult(added, skipped, failed)
        }
    }

    /** 只允许通过已有的本机标识访问持久授权，目录授权失效时保留单文件读取能力。 */
    suspend fun uriFor(path: String): Uri? = playbackFile(path)?.first

    /** 一次读取同时返回地址和版本，避免重新定位后从新文件中段继续旧的读取请求。 */
    suspend fun playbackFile(id: String): Pair<Uri, Long>? = withContext(Dispatchers.IO) {
        if (!isDeviceId(id)) return@withContext null
        val file = dao.find(id)?.takeUnless { it.unavailable } ?: return@withContext null
        val grants = readGrants()
        val direct = file.directUri?.toUri()?.takeIf { it.scheme == "content" && it in grants }
        val tree = file.treeUri?.toUri()?.takeIf { it in grants }?.let { file.treeDocument() }
        (tree ?: direct)?.let { it to file.revision }
    }

    /** 只接受系统选择器返回的单文档，拒绝网络地址、目录、空文件和无法打开的文档。 */
    private fun readFile(uri: Uri): DeviceMedia {
        // 部分系统选择器不对调用方公开提供方清单。按返回的文档结构、实际读取和持久授权逐项验证。
        require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
        val authority = requireNotNull(uri.authority)
        val documentId = DocumentsContract.getDocumentId(uri).also { require(it.isNotBlank()) }
        val fields = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        val item = requireNotNull(resolver.query(uri, fields, null, null, null)).use { row ->
            require(row.moveToFirst())
            fun text(field: String) = row.getColumnIndex(field).takeIf { it >= 0 }?.let(row::getString)
            val name = requireNotNull(text(Document.COLUMN_DISPLAY_NAME))
            val kind = requireNotNull(deviceKind(name, text(Document.COLUMN_MIME_TYPE) ?: resolver.getType(uri)))
            DeviceMedia(newDeviceId(), authority, documentId, name, kind, directUri = uri.toString(),
                size = text(Document.COLUMN_SIZE)?.toLongOrNull()?.takeIf { it >= 0 },
                modified = text(Document.COLUMN_LAST_MODIFIED)?.toLongOrNull()?.takeIf { it > 0 })
        }
        require(item.size != 0L)
        requireNotNull(resolver.openAssetFileDescriptor(uri, "r")).use { require(it.length != 0L) }
        return item
    }

    /** 临时选择授权会在重启后失效，恢复播放只能使用持久的读取授权。 */
    private fun readGrants(): Set<Uri> = resolver.persistedUriPermissions
        .filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri }

    /** 授权与索引间不留取消窗口。提交失败仅回收刚申请的权限，绝不影响原有授权。 */
    private suspend fun withReadGrant(uri: Uri, grants: MutableSet<Uri>, save: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            val fresh = uri !in grants
            if (fresh) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                save()
                grants.add(uri)
            } catch (error: Exception) {
                if (fresh) releaseReadGrant(uri)
                throw error
            }
        }
    }

    /** 只撤销读权限。提供方已经撤销时无需再处理。 */
    private fun releaseReadGrant(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: RuntimeException) {
            // 提供方可能已被移除，不让旧授权的清理失败回滚已经提交的新索引。
        }
    }
}
