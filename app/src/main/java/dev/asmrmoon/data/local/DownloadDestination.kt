package dev.asmrmoon.data.local

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** 在成功关闭输出流后才发布下载。失败时仅清理本任务新建的文件，不覆盖同名作品。 */
internal class DownloadDestination(private val context: Context) {
    suspend fun save(item: MediaEntry, write: suspend (OutputStream) -> Unit): String {
        val archive = item.kind == MediaType.FOLDER || item.kind == MediaType.HLS
        val name = if (archive) item.name + ".zip" else item.name
        if (Build.VERSION.SDK_INT >= 29) {
            val store = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (archive) "application/zip" else
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase()) ?: "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AsmrMoon")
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
                return "下载/AsmrMoon"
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
            return dir.absolutePath
        } finally { temp.delete() }
    }
}
