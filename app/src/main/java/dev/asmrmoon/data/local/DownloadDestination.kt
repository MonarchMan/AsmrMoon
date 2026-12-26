package dev.asmrmoon.data.local

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import androidx.core.content.FileProvider
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 在成功关闭输出流后才发布下载。失败时仅清理本任务新建的文件，不覆盖同名作品。 */
internal class DownloadDestination(private val context: Context) {
    private val folder = Environment.DIRECTORY_DOWNLOADS + "/AsmrMoon"

    /** 1、只取已发布的 URI，用于剔除索引中已经被移走或删除的文件。 */
    suspend fun publishedUris(): Set<String> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID),
                "relative_path = ? AND is_pending = 0 AND owner_package_name = ?",
                arrayOf("$folder/", context.packageName), null)?.use { cursor ->
                buildSet {
                    while (cursor.moveToNext()) add(ContentUris.withAppendedId(uri, cursor.getLong(0)).toString())
                }
            } ?: throw IOException("无法读取下载目录")
        } else {
            val files = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
                ?: throw IOException("下载存储不可用")
            files.filter { it.isFile && it.extension != "part" }.mapTo(hashSetOf()) {
                FileProvider.getUriForFile(context, context.packageName + ".downloads", it).toString()
            }
        }
    }

    /** 单项复用按 URI 查询归属，避免更新大合集时为每条作品枚举整个下载区。 */
    suspend fun published(uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT < 29) return uri.toString() in publishedUris()
        val id = uri.lastPathSegment?.toLongOrNull() ?: return false
        if (ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id) != uri) return false
        return context.contentResolver.query(uri, arrayOf("_id"),
            "relative_path = ? AND is_pending = 0 AND owner_package_name = ?",
            arrayOf("$folder/", context.packageName), null)?.use { it.moveToFirst() }
            ?: throw IOException("无法读取下载文件")
    }

    /** 系统移动文件可能保留原 URI。把归属约束交给同一次删除，避免查询与实际删除之间发生移动。 */
    fun deletePublished(uri: Uri): Boolean {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT < 29) {
            // 旧设备只允许删除应用专属下载目录内的普通文件。
            val files = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
                ?: throw IOException("下载存储不可用")
            val file = files.firstOrNull { it.isFile && it.extension != "part" &&
                FileProvider.getUriForFile(context, context.packageName + ".downloads", it) == uri } ?: return false
            return file.delete()
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val id = uri.lastPathSegment?.toLongOrNull() ?: return false
        if (uri != ContentUris.withAppendedId(collection, id)) return false
        return resolver.delete(collection, "_id = ? AND relative_path = ? AND is_pending = 0 AND owner_package_name = ?",
            arrayOf(id.toString(), "$folder/", context.packageName)) == 1
    }

    /** 2、增量下载前实际打开已登记的公共文件，避免只按索引跳过被删除或截断的内容。 */
    fun readable(uri: Uri, expected: Long): Boolean = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == expected && expected > 0 } == true
    } catch (_: java.io.FileNotFoundException) { false }

    /** 3、仅恢复本包、本目录且仍未发布的记录。即使系统复用了旧 ID，也不改写用户已有文件。 */
    @androidx.annotation.RequiresApi(29)
    private fun lookup(marker: File): Uri? {
        val id = marker.takeIf { it.isFile }?.readText()?.toLongOrNull() ?: return null
        val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
        return context.contentResolver.query(uri, arrayOf("_id"),
            "relative_path = ? AND is_pending = 1 AND owner_package_name = ?",
            arrayOf("$folder/", context.packageName), null)?.use { if (it.moveToFirst()) uri else null }
    }

    /** 仅在取消任务或清理失效断点时调用。 */
    fun discard(marker: File) {
        if (Build.VERSION.SDK_INT >= 29) lookup(marker)?.let {
            if (context.contentResolver.delete(it, null, null) == 0) return
        }
        marker.delete()
    }

    /** 系统待发布文件不在应用私有目录内，统计时另行计入。 */
    fun pendingSize(marker: File): Long {
        if (Build.VERSION.SDK_INT < 29) return 0
        val uri = lookup(marker) ?: return 0
        return try { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0) } ?: 0 }
        catch (_: java.io.FileNotFoundException) { 0L }
    }

    @androidx.annotation.RequiresApi(29)
    fun pending(name: String, temp: File): DownloadSink.Pending {
        val marker = File(temp.path + ".pending")
        marker.parentFile?.mkdirs()
        val store = context.contentResolver
        lookup(marker)?.let { return DownloadSink.Pending(store, it, marker) }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE,
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase()) ?: "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = store.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException()
        try {
            marker.writeText(ContentUris.parseId(uri).toString())
            return DownloadSink.Pending(store, uri, marker)
        } catch (e: Exception) { store.delete(uri, null, null); throw e }
    }

    /** 4、旧版已有私有断点时继续原文件，完成后再复制。 */
    suspend fun save(name: String, beforePublish: (Uri) -> Unit, write: suspend (OutputStream) -> Unit): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val temp = File(context.cacheDir, java.util.UUID.randomUUID().toString())
            val file = pending(name, temp)
            try {
                file.open(0).use { write(it) }
                beforePublish(file.uri)
                return file.publish()
            } finally { discard(File(temp.path + ".pending")) }
        }
        // Android 8 和 9 使用应用专属下载目录，无需申请整个存储空间的写权限。
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("下载存储不可用")
        val temp = File.createTempFile("download-", ".part", dir)
        try {
            temp.outputStream().use { write(it) }
            var file = File(dir, name)
            var index = 1
            while (file.exists()) file = File(dir, "(" + index++ + ") " + name)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".downloads", file)
            beforePublish(uri)
            if (!temp.renameTo(file)) throw IOException("无法保存下载文件")
            return uri
        } finally { temp.delete() }
    }
}
