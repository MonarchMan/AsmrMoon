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

    /** 2、增量下载前实际打开已登记的公共文件，避免只按索引跳过被删除或截断的内容。 */
    fun readable(uri: Uri, expected: Long): Boolean = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == expected && expected > 0 } == true
    } catch (_: java.io.FileNotFoundException) { false }

    /** 3、写入完成才向系统和本地列表发布。 */
    suspend fun save(name: String, write: suspend (OutputStream) -> Unit): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val store = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE,
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase()) ?: "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = store.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("无法创建下载文件")
            var published = false
            try {
                val output = store.openOutputStream(uri) ?: throw IOException("下载目录不可写")
                output.use { write(it) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (store.update(uri, values, null, null) != 1) throw IOException("无法发布下载文件")
                published = true
                return uri
            } finally {
                if (!published) store.delete(uri, null, null)
            }
        }
        // Android 8 和 9 使用应用专属下载目录，无需申请整个存储空间的写权限。
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("下载存储不可用")
        val temp = File.createTempFile("download-", ".part", dir)
        try {
            temp.outputStream().use { write(it) }
            var file = File(dir, name)
            var index = 1
            while (file.exists()) file = File(dir, "(" + index++ + ") " + name)
            if (!temp.renameTo(file)) throw IOException("无法保存下载文件")
            return FileProvider.getUriForFile(context, context.packageName + ".downloads", file)
        } finally { temp.delete() }
    }
}
