package dev.asmrmoon.model

/** 顶层排序按 MoonChat 提供的独立游标取页，回复层使用固定的 hot 顺序。 */
enum class CommentOrder(val wire: String, val title: String) {
    NEWEST("newest", "最新"), TOP("top", "热门"), RELEVANT("relevant", "相关")
}

class Permissions(val delete: Boolean)
class Comment(val id: Long, val author: Author?, val html: String?, val reply_count: Int,
    val created_at: String?, val can: Permissions?, val my_vote: Int, val up: Int, val down: Int)
