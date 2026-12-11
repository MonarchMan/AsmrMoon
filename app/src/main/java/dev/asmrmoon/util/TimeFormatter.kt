package dev.asmrmoon.util

internal fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

internal fun duration(seconds: Long): String =
    if (seconds < 60) "${seconds}秒" else "${seconds / 3600}小时 ${seconds % 3600 / 60}分钟"

internal fun modifiedDate(raw: String?): String? {
    if (raw.isNullOrBlank() || raw.startsWith("0001-")) return null
    return runCatching {
        java.time.OffsetDateTime.parse(raw).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    }.getOrNull() ?: runCatching { java.time.LocalDate.parse(raw.take(10)).toString() }.getOrNull()
}
