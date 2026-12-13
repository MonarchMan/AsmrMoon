package dev.asmrmoon.data.cache

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import okio.ByteString.Companion.encodeUtf8

/** 取帧器返回编码尺寸，先还原旋转方向。Media3 的显示尺寸已经旋转过，不走此转换。 */
internal fun metadataAspect(width: Int, height: Int, rotation: Int): Float? {
    if (width <= 0 || height <= 0 || rotation % 90 != 0) return null
    return if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width
}

/** 仅落盘不可逆的会话与逻辑路径组合摘要，签名地址和账号均不写入画幅索引。 */
internal fun aspectKey(scope: String, path: String) = ("${scope.length}:$scope$path").encodeUtf8().sha256().hex()

/** 由 VideoFrameCache 的 IO 写锁串行访问。容量独立于图片，封面被淘汰后仍可立即恢复画幅。 */
internal class VideoAspectCache(private val file: File) {
    private data class Entry(val ratio: Float, val measured: Boolean, val saved: Long)
    private val records = linkedMapOf<String, Entry>()
    private val pending = File(file.parentFile, file.name + ".tmp")
    private var loaded = false

    /** 1、只在首次访问时读索引。损坏或过期仅造成缓存未命中，不影响播放和断点。 */
    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val count = input.readInt()
                if (count !in 0..LIMIT) throw IOException()
                repeat(count) {
                    val key = input.readUTF()
                    val entry = Entry(input.readFloat(), input.readBoolean(), input.readLong())
                    if (key.length == 64 && entry.ratio.isFinite() && entry.ratio > 0) records[key] = entry
                }
            }
        } catch (_: IOException) { records.clear() }
    }

    fun get(key: String, now: Long = System.currentTimeMillis()): Float? {
        load()
        return records[key]?.takeIf { now - it.saved in 0 until 30 * DAY }?.ratio
    }

    /** 2、实际解码结果可纠正取帧估算，迟到的取帧结果不能覆盖播放器实测值。 */
    fun put(key: String, ratio: Float, measured: Boolean, now: Long = System.currentTimeMillis()) {
        if (!ratio.isFinite() || ratio <= 0) return
        val known = get(key, now)
        val previous = records[key]
        if (known != null && previous != null) {
            if (previous.measured && !measured) return
            if (known == ratio && measured == previous.measured && now - previous.saved < DAY) return
        }
        records.remove(key)
        records[key] = Entry(ratio, measured, now)
        if (records.size > LIMIT) records.remove(records.keys.first())
        try {
            DataOutputStream(pending.outputStream().buffered()).use { output ->
                output.writeInt(records.size)
                for ((id, entry) in records) {
                    output.writeUTF(id)
                    output.writeFloat(entry.ratio)
                    output.writeBoolean(entry.measured)
                    output.writeLong(entry.saved)
                }
            }
            if (!pending.renameTo(file)) pending.delete()
        } catch (_: IOException) { pending.delete() }
    }

    fun bytes() = file.length() + pending.length()

    fun clear() {
        records.clear()
        loaded = true
        file.delete()
        pending.delete()
    }

    private companion object { const val LIMIT = 512 }
}
