package dev.asmrmoon.domain

import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.model.Comment

/** 单个父评论的直接回复。预览没有游标，hasMore 为真且 next 为空表示需要补取第一页。 */
internal data class ReplyPage(
    val rows: List<Comment>,
    val next: String?,
    val hasMore: Boolean,
    private val visited: Set<String> = emptySet(),
) {
    companion object {
        /** 1、只按直接回复数判断预览是否完整，孙级回复由其父评论独立展开。 */
        fun preview(parent: Comment): ReplyPage {
            val rows = directReplies(parent.id, parent.children).values.toList()
            return ReplyPage(rows, null, parent.more_children > 0 || parent.reply_count > rows.size)
        }

        /** 兼容旧响应省略父编号的情况，拒绝无效编号、自引用和明确属于其他楼的回复。 */
        private fun directReplies(parentId: Long, items: List<Comment>?): Map<Long, Comment> =
            items.orEmpty().filterNotNull().filter {
                it.id > 0 && it.id != parentId && (it.parent_id == null || it.parent_id == parentId)
            }.associateBy { it.id }
    }

    /** 2、分页从头返回时保留已显示行的位置，以最新内容覆盖预览；结束以服务端游标为准。 */
    fun merge(parentId: Long, page: CommentPage): ReplyPage {
        val merged = rows.associateByTo(linkedMapOf()) { it.id }
        merged.putAll(directReplies(parentId, page.items))
        // 防止站点重复返回当前游标或在多个游标间循环。
        val used = if (next == null) visited else visited + next
        val cursor = page.next_cursor?.takeIf { it.isNotBlank() && it !in used }
        return ReplyPage(merged.values.toList(), cursor, cursor != null, used)
    }
}
