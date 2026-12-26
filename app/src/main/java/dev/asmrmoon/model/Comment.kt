package dev.asmrmoon.model

/** 顶层排序按 MoonChat 提供的独立游标取页，回复层使用固定的 hot 顺序。 */
enum class CommentOrder(val wire: String, val title: String) {
    NEWEST("newest", "最新"), TOP("top", "热门"), RELEVANT("relevant", "相关")
}

class Permissions(val delete: Boolean)

/** 被回复对象仅用于楼内称呼，不能以显示名称推断所属楼层。 */
data class ReplyTarget(val id: Long, val name: String?)

/** reply_count 是直接回复数，descendant_count 包含更深层的回复。children 只是一组可选预览。 */
data class Comment(
    val id: Long,
    val author: Author?,
    val html: String?,
    val reply_count: Int,
    val created_at: String?,
    val can: Permissions?,
    val my_vote: Int,
    val up: Int,
    val down: Int,
    val parent_id: Long? = null,
    val root_id: Long? = null,
    val depth: Int = 0,
    val children: List<Comment>? = null,
    val more_children: Int = 0,
    val descendant_count: Int = 0,
    val reply_to: ReplyTarget? = null,
)
