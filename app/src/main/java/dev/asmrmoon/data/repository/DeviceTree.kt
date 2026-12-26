package dev.asmrmoon.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants
import androidx.core.net.toUri
import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.newDeviceId
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 一次完整的目录快照。读取中断、提供方仍在加载时不发布半份结果。 */
internal data class DeviceTree(val folders: List<DeviceFolder>, val files: List<DeviceMedia>)

/** 在授权树内逐层查询。提供方的文档 ID 是不透明标识，不能按斜杠拆分或推测本地路径。 */
internal suspend fun ContentResolver.scanDeviceTree(uri: Uri, known: List<DeviceFolder>): DeviceTree {
    require(uri.scheme == "content" && !uri.authority.isNullOrBlank() && DocumentsContract.isTreeUri(uri))
    val authority = requireNotNull(uri.authority)
    val root = DocumentsContract.getTreeDocumentId(uri).also { require(it.isNotBlank()) }
    val previous = known.filter { it.authority == authority }.associateBy { it.documentId }
    val fields = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    val folders = mutableListOf<DeviceFolder>()
    val files = mutableListOf<DeviceMedia>()
    val visited = mutableSetOf<String>()

    // 1、首个查询验证目录本身，后续查询始终使用用户本次授予的树地址。
    suspend fun read(address: Uri, parent: DeviceFolder?) {
        val context = currentCoroutineContext()
        context.ensureActive()
        requireNotNull(query(address, fields, null, null, null)).use { row ->
            fun text(field: String) = row.getColumnIndex(field).takeIf { it >= 0 }?.let(row::getString)
            while (row.moveToNext()) {
                context.ensureActive()
                val documentId = requireNotNull(text(Document.COLUMN_DOCUMENT_ID))
                val name = text(Document.COLUMN_DISPLAY_NAME)?.takeIf { it.isNotBlank() } ?: continue
                if (documentId.isEmpty() || !visited.add(documentId)) continue
                val mime = text(Document.COLUMN_MIME_TYPE)
                if (parent == null) require(documentId == root && mime == Document.MIME_TYPE_DIR)
                if (mime == Document.MIME_TYPE_DIR) {
                    // 1.a、已单独添加的子目录保留自身授权，后续移除上级时可以独立保留。
                    val old = previous[documentId]
                    folders += DeviceFolder(old?.id ?: newDeviceId(), authority, documentId, name,
                        parent?.id ?: old?.parentId, if (parent == null) uri.toString() else old?.treeUri)
                } else if (parent != null) {
                    val kind = deviceKind(name, mime) ?: continue
                    val size = text(Document.COLUMN_SIZE)?.toLongOrNull()?.takeIf { it >= 0 }
                    if (size == 0L) continue
                    files += DeviceMedia(newDeviceId(), authority, documentId, name, kind,
                        treeUri = uri.toString(), folderId = parent.id, size = size,
                        modified = text(Document.COLUMN_LAST_MODIFIED)?.toLongOrNull()?.takeIf { it > 0 })
                }
            }
            check(!row.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            check(row.extras.getString(DocumentsContract.EXTRA_ERROR).isNullOrBlank())
        }
    }

    // 2、每次只打开一个游标。以已发现的目录作为队列，防止深目录递归溢出或循环引用。
    read(DocumentsContract.buildDocumentUriUsingTree(uri, root), null)
    if (folders.isEmpty()) throw FileNotFoundException()
    require(folders.size == 1)
    var next = 0
    while (next < folders.size) {
        val folder = folders[next++]
        try {
            read(DocumentsContract.buildChildDocumentsUriUsingTree(uri, folder.documentId), folder)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // 子目录被移走或暂不可读不能说明整棵树已经失效，交由刷新保留原索引。
            throw IOException("目录读取不完整")
        }
    }
    return DeviceTree(folders, files)
}

/** 由已知的树授权构造子文档地址，禁止跨提供方拼接文档 ID。 */
internal fun DeviceMedia.treeDocument(): Uri? = treeUri?.toUri()
    ?.takeIf { it.scheme == "content" && it.authority == authority && DocumentsContract.isTreeUri(it) }
    ?.let { DocumentsContract.buildDocumentUriUsingTree(it, documentId) }

/** 单选和选目录可能分别经过厂商与系统文件管理器。只认可同一个普通文件，大小和名称只是候选条件。 */
internal fun ContentResolver.sameLocalFile(a: DeviceMedia, b: DeviceMedia): Boolean {
    if (a.authority == b.authority || a.fileName != b.fileName || a.size == null || a.size != b.size) return false
    val authorities = setOf("com.android.fileexplorer.documents", "com.android.externalstorage.documents")
    if (a.authority !in authorities || b.authority !in authorities) return false
    fun identity(file: DeviceMedia): Pair<Long, Long>? {
        val uri = file.treeDocument() ?: file.directUri?.toUri() ?: return null
        return try {
            openFileDescriptor(uri, "r")?.use { fd ->
                val stat = Os.fstat(fd.fileDescriptor)
                if (OsConstants.S_ISREG(stat.st_mode) && stat.st_ino > 0L && stat.st_size == file.size)
                    stat.st_dev to stat.st_ino else null
            }
        } catch (_: Exception) {
            // 无法证明两个入口指向同一个文件时，宁可保留两个独立索引。
            null
        }
    }
    val first = identity(a) ?: return false
    return first == identity(b)
}

/** 移除一个显式授权后重算每个目录最近的可用授权，孤立的显式子目录回到根层。 */
internal fun retainedFolders(folders: List<DeviceFolder>, removedId: String): Map<DeviceFolder, String> {
    val children = folders.groupBy { it.parentId }
    val pending = ArrayDeque<Pair<DeviceFolder, String?>>()
    children[null].orEmpty().forEach { pending.add(it to null) }
    val retained = linkedMapOf<DeviceFolder, String>()
    var count = 0
    while (pending.isNotEmpty()) {
        count++
        val (folder, inherited) = pending.removeFirst()
        val own = folder.treeUri.takeUnless { folder.id == removedId }
        val tree = own ?: inherited
        if (tree != null) {
            retained[folder.copy(treeUri = own, parentId = folder.parentId.takeIf { inherited != null })] = tree
        }
        children[folder.id].orEmpty().forEach { pending.add(it to tree) }
    }
    // 缺失父节点或存在环时不执行清理，避免误删无法确认归属的记录。
    check(count == folders.size)
    return retained
}
