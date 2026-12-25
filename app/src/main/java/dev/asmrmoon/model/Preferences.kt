package dev.asmrmoon.model

/** 顺序播放按队列顺序首尾相接。枚举顺序同时决定播放器按钮和设置的展示顺序。 */
enum class Mode(val title: String) { ORDER("顺序播放"), ONE("单曲循环"), RANDOM("随机播放") }

fun Mode.nextMode() = Mode.entries[(ordinal + 1) % Mode.entries.size]

data class Options(val mode: Mode = Mode.ORDER, val speed: Float = 1f)

/** 在线播放预读目标按分钟存储。旧安装及未知值沿用三分钟，独立于磁盘缓存和播放模式。 */
internal enum class BufferDuration(val minutes: Int) {
    ONE(1), TWO(2), THREE(3), FOUR(4), FIVE(5);

    companion object {
        fun fromMinutes(minutes: Int?) = entries.firstOrNull { it.minutes == minutes } ?: THREE
    }
}

/** 通用收藏入口的写入位置，旧安装和新安装都默认本地。 */
enum class FavoriteDestination(val title: String) { LOCAL("本地收藏"), SITE("站点收藏"), BOTH("全部") }

enum class Appearance(val title: String) { SYSTEM("跟随系统"), NIGHT("月夜"), DAY("晨光") }
