package dev.asmrmoon.model

enum class Mode(val title: String) { ORDER("顺序播放"), ONE("单曲循环"), ALL("列表循环"), RANDOM("随机播放") }

fun Mode.nextMode() = Mode.entries[(ordinal + 1) % Mode.entries.size]

data class Options(val mode: Mode = Mode.ORDER, val speed: Float = 1f)

enum class Appearance(val title: String) { SYSTEM("跟随系统"), NIGHT("月夜"), DAY("晨光") }
