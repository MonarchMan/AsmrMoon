package dev.asmrmoon.domain

import dev.asmrmoon.model.Comment

/** 评论列表共用一条滚动轴。正文与楼尾独立标识，展开或收起时不改变其他评论的定位键。 */
internal sealed interface ThreadRow {
    val key: String

    /** 楼内回复统一缩进。只有回复另一条回复时，才提供实际父评论来显示称呼和定位。 */
    data class Post(val item: Comment, val reply: Boolean, val parent: Comment? = null) : ThreadRow {
        override val key = "post:${item.id}"
    }

    /** 楼尾区分已缓存但未展示的回复和仍可翻页的父项，两者共用一个展开入口。 */
    data class Footer(val parent: Long, val visible: Int, val pending: List<Comment>,
        val cachedMore: Boolean = false) : ThreadRow {
        override val key = "footer:$parent"
        val hasMore get() = cachedMore || pending.isNotEmpty()
    }
}

/** 每个主楼独立计数。补入前面分支的对话时，已显示的兄弟回复和定位路径必须仍然可见。 */
internal data class ReplyWindow(val limit: Int = FIRST, val retained: Set<Long> = emptySet()) {
    companion object {
        const val FIRST = 5
        const val STEP = 10
    }

    /** 先为已有行留位，再按父子顺序补足本批。删除或失效的编号不占用名额。 */
    fun select(posts: List<ThreadRow.Post>): List<ThreadRow.Post> {
        if (posts.size <= limit) return posts
        if (retained.isEmpty()) return posts.take(limit)
        var remaining = limit - posts.count { it.item.id in retained }
        return posts.filter { it.item.id in retained || remaining-- > 0 }
    }
}

/** 主楼优先展示全部后代数。旧响应只提供直接回复数，或拆成预览和剩余数量，二者不能重复相加。 */
internal fun Comment.threadCount(): Int {
    if (descendant_count > 0) return descendant_count
    val preview = if (children.isNullOrEmpty()) 0 else ReplyPage.preview(this).rows.size
    val known = preview.toLong() + more_children.coerceAtLeast(0)
    return maxOf(reply_count, known.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
}

/** 保存尚未遍历完的兄弟回复和它们的直接父项，不依赖调用栈深度。 */
private class ThreadLevel(val parent: Comment, val items: Iterator<Comment?>)

/** 只按主楼展开。已读取的分页优先于预览，所有已知后代按父子相邻的顺序平铺，统一在楼尾续读。 */
internal fun threadRows(
    roots: List<Comment>,
    expanded: (Long) -> Boolean,
    window: (Long) -> ReplyWindow? = { null },
    page: (Long) -> ReplyPage?,
): List<ThreadRow> = buildList {
    // 1、预留顶层编号，防止前一楼的异常回复抢占后续顶层评论的位置。
    val rootIds = roots.asSequence().filterNotNull().mapTo(hashSetOf()) { it.id }
    val visited = hashSetOf<Long>()
    for (root in roots.asSequence().filterNotNull()) {
        if (root.id <= 0 || !visited.add(root.id)) continue
        add(ThreadRow.Post(root, false))
        if (!expanded(root.id)) continue

        // 2、进入父项时先登记其未读页，再遍历孩子，主楼自身的下一页始终排在最前。
        val posts = mutableListOf<ThreadRow.Post>()
        val pending = mutableListOf<Comment>()
        val levels = ArrayDeque<ThreadLevel>()
        fun descend(parent: Comment) {
            val replies = page(parent.id) ?: ReplyPage.preview(parent)
            if (replies.hasMore) pending.add(parent)
            if (replies.rows.isNotEmpty()) levels.addLast(ThreadLevel(parent, replies.rows.iterator()))
        }
        descend(root)
        while (levels.isNotEmpty()) {
            val level = levels.last()
            if (!level.items.hasNext()) {
                levels.removeLast()
                continue
            }
            // 2.a、拒绝跨楼、错挂、空行与环，不能让异常副本抢占另一楼中的真实回复。
            val item = level.items.next() ?: continue
            if (item.id <= 0 || item.id in rootIds) continue
            if (item.parent_id != null && item.parent_id != level.parent.id) continue
            if (item.root_id != null && item.root_id != root.id) continue
            if (!visited.add(item.id)) continue
            posts.add(ThreadRow.Post(item, true, level.parent.takeUnless { it.id == root.id }))
            descend(item)
        }
        // 3、按整楼去重后的数量截取，预览、分页和深层回复共享同一批名额。
        val shown = window(root.id)?.select(posts) ?: posts
        addAll(shown)
        add(ThreadRow.Footer(root.id, shown.size, pending, cachedMore = shown.size < posts.size))
    }
}
