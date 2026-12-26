package dev.asmrmoon.domain

import dev.asmrmoon.model.Comment

/** 评论列表共用一条滚动轴。正文与楼尾独立标识，展开或收起时不改变其他评论的定位键。 */
internal sealed interface ThreadRow {
    val key: String

    /** parent 是当前展开路径中的实际父楼，顶层评论没有父楼。 */
    data class Post(val item: Comment, val reply: Boolean, val parent: Long? = null) : ThreadRow {
        override val key = "post:${item.id}"
    }

    /** visible 只统计这个父楼下当前显示的后代正文，不包含楼尾、未展开回复或父楼自身。 */
    data class Footer(val parent: Long, val visible: Int) : ThreadRow {
        override val key = "footer:$parent"
    }
}

/** 每层保留遍历位置和进入时的正文总数，退出时用差值计算实际可收起的条数。 */
private class ThreadLevel(val parent: Long?, val items: Iterator<Comment?>, val start: Int)

/** 按原顺序深度优先展开回复。expanded 返回 null 表示已收起，空列表也保留加载或重试所需的楼尾。 */
internal fun threadRows(roots: List<Comment>, expanded: (Long) -> List<Comment>?): List<ThreadRow> = buildList {
    // 1、预留顶层编号，防止前一楼的异常回复抢占后续顶层评论的位置。
    val rootIds = roots.asSequence().filterNotNull().mapTo(hashSetOf()) { it.id }
    val visited = hashSetOf<Long>()
    val levels = ArrayDeque<ThreadLevel>()
    levels.addLast(ThreadLevel(null, roots.iterator(), 0))
    // 2、显式保存每一层的进度，避免长对话耗尽调用栈。
    while (levels.isNotEmpty()) {
        val level = levels.last()
        val parent = level.parent
        if (!level.items.hasNext()) {
            levels.removeLast()
            if (parent != null) add(ThreadRow.Footer(parent, visited.size - level.start))
            continue
        }
        // 2.a、站点分页可能重复、回指祖先或包含空行，每个有效编号只生成一次正文。
        val item = level.items.next() ?: continue
        if (item.id <= 0 || (parent != null && item.id in rootIds) || !visited.add(item.id)) continue
        add(ThreadRow.Post(item, parent != null, parent))
        // 2.b、仅深入已展开的父楼，保留同层余下的回复，待该楼的楼尾生成后继续。
        val replies = expanded(item.id) ?: continue
        levels.addLast(ThreadLevel(item.id, replies.iterator(), visited.size))
    }
}
