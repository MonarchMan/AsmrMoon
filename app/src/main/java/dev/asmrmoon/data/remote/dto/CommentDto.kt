package dev.asmrmoon.data.remote.dto

import dev.asmrmoon.model.Comment

class Ticket(val ticket: String?, val expires_at: Long)
class PageRights(val can_comment: Boolean, val closed: Boolean, val admin_only: Boolean,
    val comment_count: Int, val reason: String?, val settings: PageSettings? = null) {
    fun writable(enabled: Boolean) = enabled && can_comment && !closed
}
/** 是否支持图片及单条长度以服务端返回的评论页设置为准。 */
class PageSettings(val allow_images: Boolean, val max_length: Int)
class CommentPage(val items: List<Comment>?, val next_cursor: String?)
class ThreadContext(val ancestors: List<Comment>?, val focus: Comment?)
class PostComment(val content: String, val parent_id: Long?)
class Vote(val value: Int)
class Report(val reason: String)
