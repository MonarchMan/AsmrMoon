package dev.asmrmoon.domain

import dev.asmrmoon.data.remote.dto.ThreadContext
import dev.asmrmoon.model.Comment

/** 校验站点给出的主楼到目标的完整路径。作品路径已由 Discussion.context 核对，树内归属在此核对。 */
internal fun commentChain(context: ThreadContext, id: Long): List<Comment>? {
    // 1、空占位也代表路径断裂，不能跳过它并将上下两级直接相连。
    val focus = context.focus?.takeIf { id > 0 && it.id == id } ?: return null
    val ancestors: List<Comment?> = context.ancestors.orEmpty()
    val chain = ArrayList<Comment>(ancestors.size + 1)
    for (ancestor in ancestors) chain += ancestor ?: return null
    chain += focus
    // 2、严格沿用服务端顺序。旧响应可能缺少关系字段和深度，但任何已提供的关系都必须成立。
    val root = chain.first().id
    val seen = hashSetOf<Long>()
    for ((index, row) in chain.withIndex()) {
        if (row.id <= 0 || !seen.add(row.id)) return null
        if (row.root_id != null && row.root_id != root) return null
        if (row.depth != 0 && row.depth != index) return null
        // 2.a、主楼不得声明父项，回复也不能越过前一级去指向其他楼层。
        val parent = chain.getOrNull(index - 1)?.id
        if (row.parent_id != null && row.parent_id != parent) return null
        if (row.reply_to != null && row.reply_to.id != parent) return null
    }
    return chain
}

/** 将已核验路径上的直接回复补入当前楼。上下文不代表一页数据，不能覆盖已读正文、投票或分页进度。 */
internal fun ReplyPage.withContext(parent: Comment, child: Comment): ReplyPage {
    val missing = rows.none { it.id == child.id }
    val visible = if (missing) listOf(child) + rows else rows
    // 已有游标时沿用下一页。定位首次带出回复但服务端未提供总数时，保留从首页补读同楼其他回复的入口。
    val more = next != null || parent.reply_count > visible.size ||
        (parent.reply_count <= 0 && (missing || hasMore || parent.more_children > 0))
    return if (!missing && more == hasMore) this else copy(rows = visible, hasMore = more)
}
