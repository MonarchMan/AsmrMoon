package dev.asmrmoon.data.local

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.*

/** 只用于已核对归属的待发布记录。部分系统插入记录后要等首次 rw 打开才会创建实体文件。
 * 此时没有可续传字节。已发布文件和校验读取仍严格报告文件缺失，其他访问异常照常传递。
 */
internal fun ContentResolver.pendingLength(uri: Uri): Long = try {
    openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
} catch (_: FileNotFoundException) { 0L }

/** 下载目标只在恢复校验通过后从原长度追加。公共文件在完成前始终处于系统待发布状态。 */
internal interface DownloadSink {
    fun length(): Long
    fun open(offset: Long): OutputStream
    fun inputStream(): InputStream

    /** 目录文件、HLS 和旧系统沿用私有断点。 */
    class Private(private val file: File) : DownloadSink {
        override fun length() = file.length()
        override fun open(offset: Long) = FileOutputStream(file, offset > 0)
        override fun inputStream() = file.inputStream()
    }

    /** Android 10 起直接写入同一个 MediaStore 文件，避免在发布时再复制一份。 */
    @RequiresApi(29)
    class Pending(private val store: ContentResolver, val uri: Uri, private val marker: File) : DownloadSink {
        override fun length() = store.pendingLength(uri)
        override fun inputStream() = store.openInputStream(uri) ?: throw IOException()
        override fun open(offset: Long): OutputStream {
            val fd = store.openFileDescriptor(uri, "rw") ?: throw IOException()
            val out = ParcelFileDescriptor.AutoCloseOutputStream(fd)
            try {
                if (offset == 0L) out.channel.truncate(0)
                else if (out.channel.size() != offset) throw IOException()
                out.channel.position(offset)
                return out
            } catch (e: Exception) { out.close(); throw e }
        }

        /** 索引提交前的唯一公开步骤。发布失败保留断点供手动重试。 */
        fun publish(): Uri {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (store.update(uri, values, null, null) != 1) throw IOException()
            marker.delete()
            return uri
        }
    }
}
