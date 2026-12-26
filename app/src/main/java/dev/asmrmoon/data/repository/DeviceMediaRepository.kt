package dev.asmrmoon.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import dev.asmrmoon.data.local.database.LibraryDatabase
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
    val changed = size != incoming.size || modified != incoming.modified || kind != incoming.kind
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
internal class DeviceMediaRepository(context: Context, database: LibraryDatabase) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val dao = database.deviceMedia()
    private val gate = Mutex()

    val entries: Flow<List<MediaEntry>> = dao.observe().map { rows -> rows.map { it.asEntry() } }
        .flowOn(Dispatchers.IO)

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
                    val previous = dao.byDocument(item.authority, item.documentId)
                    val merged = previous?.mergeDocument(item) ?: item
                    // 2、仅在确认可读后申请持久授权。授权与索引间不留取消窗口。
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        if (uri !in grants) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        try {
                            if (merged != previous) dao.save(merged)
                        } catch (error: Exception) {
                            // 2.a、只回收本次新增且尚未写入索引的授权，保留已存在的授权。
                            if (uri !in grants) releaseReadGrant(uri)
                            throw error
                        }
                        grants += uri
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

    /** 只允许通过已有的本机标识访问持久授权；单文件授权失效时可使用同一文档的目录授权。 */
    suspend fun uriFor(path: String): Uri? = withContext(Dispatchers.IO) {
        if (!isDeviceId(path)) return@withContext null
        val file = dao.find(path)?.takeUnless { it.unavailable } ?: return@withContext null
        val grants = readGrants()
        fun granted(raw: String?) = raw?.toUri()?.takeIf {
            it.scheme == "content" && it.authority == file.authority && it in grants
        }
        granted(file.directUri)?.takeIf { DocumentsContract.getDocumentId(it) == file.documentId }
            ?: granted(file.treeUri)?.takeIf(DocumentsContract::isTreeUri)?.let {
                DocumentsContract.buildDocumentUriUsingTree(it, file.documentId)
            }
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

    /** 只撤销读权限。提供方已经撤销时无需再处理。 */
    private fun releaseReadGrant(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // 文档在保存失败前已被移走。
        }
    }
}
