package dev.asmrmoon.model

/** 站点搜索返回的条目类型，对应 /api/fs/search 的 scope。 */
enum class SearchKind(val scope: Int) { ALL(0), FOLDERS(1), FILES(2) }
