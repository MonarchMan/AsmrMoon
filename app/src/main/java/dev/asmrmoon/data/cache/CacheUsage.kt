package dev.asmrmoon.data.cache

/** 设置页可单独管理的磁盘缓存，数据量以有效载荷字节数计。 */
internal enum class CacheGroup(val title: String) {
    CATALOG("目录与元数据"), IMAGES("封面图片"), FRAMES("视频缩略帧"), MEDIA("播放缓存")
}
