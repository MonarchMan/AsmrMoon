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
/** 部分上下文响应带页面归属，不能将其他页面的同名资源当成本次定位的目标。 */
class CommentLocation(val key: String?)
class ThreadContext(val ancestors: List<Comment>?, val focus: Comment?, val page: CommentLocation?)
class PostComment(val content: String, val parent_id: Long?)
class Vote(val value: Int)
class Report(val reason: String)
