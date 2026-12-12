package dev.asmrmoon.data.local

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Scale
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 系统选择器返回的本地图片。只读取受限大小的图像并重新编码，移除原始位置元数据。 */
internal suspend fun Context.selectedImage(uri: Uri, avatar: Boolean) = withContext(Dispatchers.IO) {
    require(uri.scheme == "content")
    // 1、复用 Coil 的采样与 EXIF 方向处理。私有草稿不写缓存，禁止回退到网络。
    val bound = if (avatar) 768 else 1920
    val request = ImageRequest.Builder(this@selectedImage).data(uri).size(bound, bound).scale(Scale.FIT)
        .allowHardware(false).networkCachePolicy(CachePolicy.DISABLED)
        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
    val source = requireNotNull(imageLoader.execute(request).drawable).toBitmap()
    // 2、头像居中裁剪，评论保留完整画幅。
    val side = minOf(source.width, source.height)
    val width = if (avatar) side else source.width
    val height = if (avatar) side else source.height
    val result = Bitmap.createBitmap(source, (source.width - width) / 2, (source.height - height) / 2, width, height)
    ByteArrayOutputStream().use {
        check(result.compress(Bitmap.CompressFormat.JPEG, 90, it))
        it.toByteArray()
    }
}
