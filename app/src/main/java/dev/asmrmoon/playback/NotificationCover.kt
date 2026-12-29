package dev.asmrmoon.playback

import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import dev.asmrmoon.MoonApp
import dev.asmrmoon.R
import dev.asmrmoon.model.MediaEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** 使用本机已缓存的视频帧生成系统媒体卡片专用缩略图。角标留出圆角裁切空间。 */
internal suspend fun notificationCover(app: MoonApp, item: MediaEntry): ByteArray = withContext(Dispatchers.IO) {
    val size = 256
    val bitmap = androidx.core.graphics.createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val file = app.frames.cached(item, app.account.username.value)
    val frame = file?.let { BitmapFactory.decodeFile(it.path) }
    if (frame != null) {
        val side = minOf(frame.width, frame.height)
        val x = (frame.width - side) / 2
        val y = (frame.height - side) / 2
        canvas.drawBitmap(frame, Rect(x, y, x + side, y + side), Rect(0, 0, size, size), paint)
        frame.recycle()
    } else {
        paint.shader = LinearGradient(0f, 0f, 0f, 256f, intArrayOf(0xff29284f.toInt(), 0xffab8cae.toInt(),
            0xffefbdab.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xffffefcc.toInt()
        canvas.drawCircle(178f, 88f, 29f, paint)
        paint.color = 0xff494263.toInt()
        canvas.drawPath(Path().apply { moveTo(0f, 168f); quadTo(60f, 128f, 151f, 192f)
            quadTo(206f, 145f, 256f, 168f); lineTo(256f, 256f); lineTo(0f, 256f); close() }, paint)
    }
    // 媒体封面使用彩色自适应图标，沿用原有的 56 px 圆形角标范围。
    canvas.clipPath(Path().apply { addCircle(213f, 213f, 28f, Path.Direction.CW) })
    ResourcesCompat.getDrawable(app.resources, R.mipmap.ic_moon, app.theme)?.apply {
        setBounds(185, 185, 241, 241)
        draw(canvas)
    }
    ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        out.toByteArray()
    }
}
