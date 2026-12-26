package dev.asmrmoon.util

fun childPath(parent: String, name: String) =
    "/" + listOf(parent.trim('/'), name.trim('/')).filter { it.isNotEmpty() }.joinToString("/")

/** 查找逻辑路径的严格上级，只沿完整路径段匹配。收藏逐级归入最近目录，下载归档取最外层。 */
internal inline fun ancestorFolder(path: String, outermost: Boolean = false, matches: (String) -> Boolean): String? {
    var end = if (outermost) path.indexOf('/', 1) else path.lastIndexOf('/')
    while (end > 0) {
        val candidate = path.substring(0, end)
        if (matches(candidate)) return candidate
        end = if (outermost) path.indexOf('/', end + 1) else path.lastIndexOf('/', end - 1)
    }
    return null
}
