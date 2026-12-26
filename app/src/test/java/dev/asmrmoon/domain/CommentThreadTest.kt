package dev.asmrmoon.domain

import com.google.gson.Gson
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.domain.ThreadRow.Footer
import dev.asmrmoon.domain.ThreadRow.Post
import dev.asmrmoon.model.Comment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 校验楼内正文与楼尾的相对位置、实际父楼以及展开时的稳定标识。 */
class CommentThreadTest {
    private fun post(id: Long) = Comment(id, null, null, 0, null, null, 0, 0, 0)

    @Test fun collapsedSkipsChildrenAndExpandedEmptyStillHasFooter() {
        assertTrue(threadRows(emptyList()) { error("无评论时不读取展开状态") }.isEmpty())
        val parent = post(1).copy(children = listOf(post(2)), reply_count = 1)
        val rows = threadRows(listOf(parent, post(3))) { id ->
            when (id) {
                1L -> null
                3L -> emptyList()
                else -> error("不能遍历收起的楼层")
            }
        }
        assertEquals(listOf(Post(parent, false), Post(post(3), false), Footer(3, 0)), rows)
    }

    @Test fun depthFirstRowsUseExpandedParentAndCountOnlyVisibleDescendants() {
        val expanded = mapOf(
            1L to listOf(post(2), post(4)),
            2L to listOf(post(3)),
            3L to emptyList(),
            5L to listOf(post(6)),
        )
        val rows = threadRows(listOf(post(1), post(5)), expanded::get)
        assertEquals(
            listOf(
                Post(post(1), false),
                Post(post(2), true, 1),
                Post(post(3), true, 2),
                Footer(3, 0),
                Footer(2, 1),
                Post(post(4), true, 1),
                Footer(1, 3),
                Post(post(5), false),
                Post(post(6), true, 5),
                Footer(5, 1),
            ),
            rows,
        )
        assertEquals(
            listOf("post:1", "post:2", "post:3", "footer:3", "footer:2", "post:4", "footer:1", "post:5", "post:6", "footer:5"),
            rows.map { it.key },
        )
        val collapsed = threadRows(listOf(post(1), post(5)), (expanded - 2L)::get)
        assertEquals(Footer(1, 2), collapsed[3])
        assertEquals(rows.takeLast(3), collapsed.takeLast(3))
    }

    @Test fun rootsHavePriorityAndCyclesNeverDuplicatePostsOrFooters() {
        val expanded = mapOf(
            1L to listOf(post(1), post(2), post(2), post(4).copy(html = "旧预览")),
            2L to listOf(post(3)),
            3L to listOf(post(2), post(1)),
            4L to listOf(post(3)),
        )
        val roots = listOf(post(1), post(4), post(4))
        val calls = mutableListOf<Long>()
        val rows = threadRows(roots) { id -> calls.add(id); expanded[id] }
        assertEquals(listOf(1L, 2L, 3L, 4L), calls)
        assertEquals(
            listOf(
                Post(post(1), false), Post(post(2), true, 1), Post(post(3), true, 2),
                Footer(3, 0), Footer(2, 1), Footer(1, 2), Post(post(4), false), Footer(4, 0),
            ),
            rows,
        )
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun nullAndInvalidRowsDoNotOccupyAKeyOrIncreaseCounts() {
        val page = Gson().fromJson("""{"items":[null,{},{"id":-1},{"id":1}]}""", CommentPage::class.java)
        val rows = threadRows(page.items.orEmpty()) { page.items }
        assertEquals(listOf("post:1", "footer:1"), rows.map { it.key })
        assertEquals(Footer(1, 0), rows.last())
    }

    @Test fun deepConversationDoesNotExhaustCallStack() {
        val depth = 20_000
        val rows = threadRows(listOf(post(1))) { id -> if (id < depth) listOf(post(id + 1)) else null }
        assertEquals(depth * 2 - 1, rows.size)
        assertEquals("post:$depth", rows[depth - 1].key)
        assertEquals(Footer(1, depth - 1), rows.last())
    }
}
