package dev.asmrmoon.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Scale
import dev.asmrmoon.data.cache.DeviceCovers
import dev.asmrmoon.data.cache.deviceCoverKey
import dev.asmrmoon.data.local.dao.MetadataResult
import dev.asmrmoon.data.local.dao.MetadataTask
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 读取器给出的是编码尺寸。宽高无效时留空，方向未知时不错误交换宽高。 */
internal fun deviceSize(width: Int?, height: Int?, rotation: Int?): Pair<Int, Int>? {
    if (width == null || height == null || width <= 0 || height <= 0) return null
    return if ((rotation ?: 0) % 180 in setOf(90, -90)) height to width else width to height
}

/** 标签来自外部文件，去除控制字符并限制长度。空白标题交给文件名兜底。 */
internal fun deviceTag(raw: String?) = raw?.take(512)?.filterNot(Char::isISOControl)?.trim()?.ifBlank { null }

/** 只读取导入仓库已授权的原件。索引按批补全，图片仅在封面可见时提取。 */
internal class DeviceMetadataReader(context: Context, database: LibraryDatabase,
    private val repository: DeviceMediaRepository) {
    private val app = context.applicationContext
    private val dao = database.deviceMetadata()
    private val covers = DeviceCovers(app)
    private val decoders = Semaphore(2)

    /** 1、进程启动和索引变化时处理未提取版本。单个损坏文件不能让队列反复重试。 */
    suspend fun observe() = withContext(Dispatchers.IO) {
        dao.pending().distinctUntilChanged().conflate().collect { tasks ->
            if (tasks.isEmpty()) return@collect
            val results = tasks.map { task ->
                ensureActive()
                read(task.id) { metadata(task) } ?: MetadataResult(task)
            }
            ensureActive()
            dao.saveBatch(results)
        }
    }

    /** 2、更新媒体标签和画幅，保持原始文件名与授权不变。 */
    private fun MediaMetadataRetriever.metadata(task: MetadataTask): MetadataResult {
        val size = deviceSize(extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull())
        return MetadataResult(task,
            deviceTag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)),
            deviceTag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                ?: deviceTag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)),
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
            size?.first, size?.second)
    }

    /** 3、设备图片只从本机读取，缓存未命中时也不请求站点缩略图。 */
    suspend fun cover(item: MediaEntry): ByteArray? = withContext(Dispatchers.IO) {
        if (item.origin != MediaOrigin.DEVICE || item.device == null || item.unavailable) return@withContext null
        covers.load(deviceCoverKey(item)) {
            read(item.path) {
                val bitmap = when (item.kind) {
                    MediaType.AUDIO -> embeddedPicture?.let { artwork(it) }
                    MediaType.VIDEO -> thumbnail()
                    else -> null
                } ?: return@read null
                try {
                    ByteArrayOutputStream().use {
                        if (bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) it.toByteArray() else null
                    }
                } finally { bitmap.recycle() }
            }
        }
    }

    /** 图片清理不修改原件、元数据或版本号。 */
    fun clearMemory() = covers.clearMemory()

    /** 只按文档 ID 取回有效授权，及时释放系统提取器。提供方错误不携带路径传回页面。 */
    private suspend fun <T> read(id: String, block: suspend MediaMetadataRetriever.() -> T): T? {
        return try {
            val uri = repository.uriFor(id) ?: return null
            decoders.withPermit {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(app, uri)
                    reader.block()
                } finally { reader.release() }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    /** 复用 Coil 的采样和 EXIF 方向处理，不保留整张专辑原图。 */
    private suspend fun artwork(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > 16 * 1024 * 1024) return null
        val request = ImageRequest.Builder(app).data(bytes).size(512, 512).scale(Scale.FIT)
            .allowHardware(false).networkCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        return app.imageLoader.execute(request).drawable?.toBitmap()
    }

    /** 优先让系统按比例缩小视频帧。Android 8.0 只能先解码原帧，避开超大画面。 */
    private fun MediaMetadataRetriever.thumbnail(): Bitmap? {
        if (Build.VERSION.SDK_INT >= 27)
            return getScaledFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
        val width = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
        val height = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
        if (width.toLong() * height !in 1L..4_194_304L) return null
        val original = frameAtTime ?: return null
        val factor = 512f / maxOf(original.width, original.height)
        if (factor >= 1f) return original
        return try {
            original.scale((original.width * factor).toInt().coerceAtLeast(1),
                (original.height * factor).toInt().coerceAtLeast(1))
        } finally { original.recycle() }
    }
}
