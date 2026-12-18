package dev.asmrmoon.data.local

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dev.asmrmoon.data.cache.DAY
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.ByteString.Companion.encodeUtf8
import java.io.File

/** 下载目录的头像是离线资料。仅在 IO 协程串行访问，普通缓存清理不会移除它。 */
internal class DownloadAvatars(private val context: Context) {
    private val dir = File(context.filesDir, "download-avatars")
    private fun target(path: String) = File(dir, path.encodeUtf8().sha256().hex() + ".png")

    /** 1、只保留有下载或任务引用的作者。首次读取必须使用真实数据库快照。 */
    fun reconcile(paths: Set<String>): Map<String, File> {
        val wanted = paths.associateWith(::target)
        val keep = wanted.values.toHashSet()
        dir.listFiles()?.filterNot { it in keep }?.forEach { it.delete() }
        return wanted.filterValues { it.isFile && it.length() > 0 }
    }

    /** 2、复用封面缓存，只保存小图。临时文件完整写入后才对列表可见。 */
    suspend fun save(path: String, url: String): File? {
        if ('?' in url) return null
        val request = ImageRequest.Builder(context).data(url).size(192).allowHardware(false)
            .diskCacheKey("art:${System.currentTimeMillis() / (7 * DAY)}:$url").build()
        val image = context.imageLoader.execute(request) as? SuccessResult ?: return null
        val bitmap = image.drawable.toBitmap()
        dir.mkdirs()
        val output = target(path)
        val temp = File(dir, output.name + ".tmp")
        try {
            if (!temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }) return null
            currentCoroutineContext().ensureActive()
            return output.takeIf { temp.renameTo(it) }
        } finally { temp.delete() }
    }
}
