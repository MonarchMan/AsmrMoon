package dev.asmrmoon.model

/** 本机歌单。只保存逻辑路径和用户指定的顺序，不持有网址、账号凭据或下载文件。 */
internal data class Playlist(val id: String, val name: String, val paths: List<String>,
    val creationIndex: Int = 0, val added: List<String> = paths)
