package dev.asmrmoon.domain

import com.google.gson.Gson
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.domain.ThreadRow.Footer
import dev.asmrmoon.domain.ThreadRow.Post
import dev.asmrmoon.model.Comment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主楼内的所有回复共享一个楼尾，嵌套关系只保留在展示顺序、称呼与分页来源中。 */
class CommentThreadTest {
    private fun post(id: Long) = Comment(id, null, null, 0, null, null, 0, 0, 0)
    private fun page(vararg posts: Comment) = ReplyPage(posts.toList(), null, false)

    @Test fun collapsedSkipsChildrenAndExpandedEmptyStillHasFooter() {
        assertTrue(threadRows(emptyList(), { error("没有主楼") }) { error("没有回复") }.isEmpty())
        val parent = post(1).copy(children = listOf(post(2)), reply_count = 1)
        val rows = threadRows(listOf(parent, post(3)), { it == 3L }) { id ->
            assertEquals(3L, id)
            page()
        }
        assertEquals(listOf(Post(parent, false), Post(post(3), false), Footer(3, 0, emptyList())), rows)
    }

    @Test fun onlyRootsControlExpansionAndNestedPreviewAppearsBesideItsParent() {
        val child = post(2).copy(children = listOf(post(3)))
        val pages = mapOf(
            1L to page(child, post(4)),
            5L to page(post(6)),
        )
        val roots = listOf(post(1), post(5))
        val checks = mutableListOf<Long>()
        val rows = threadRows(roots, { checks.add(it); true }, page = pages::get)
        assertEquals(listOf(1L, 5L), checks)
        assertEquals(
            listOf(
                Post(post(1), false),
                Post(child, true),
                Post(post(3), true, child),
                Post(post(4), true),
                Footer(1, 3, emptyList()),
                Post(post(5), false),
                Post(post(6), true),
                Footer(5, 1, emptyList()),
            ),
            rows,
        )
        assertSame(child, (rows[2] as Post).parent)
        assertEquals(
            listOf("post:1", "post:2", "post:3", "post:4", "footer:1", "post:5", "post:6", "footer:5"),
            rows.map { it.key },
        )
        val collapsed = threadRows(roots, { it == 5L }, page = pages::get)
        assertEquals(4, collapsed.size)
        assertEquals(rows.takeLast(3), collapsed.takeLast(3))
    }

    @Test fun footerListsUnreadParentsInDisplayOrderAndPrefersSavedPagesToPreviews() {
        val deep = post(3).copy(more_children = 2)
        val child = post(2).copy(children = listOf(deep), reply_count = 3)
        val sibling = post(4).copy(reply_count = 1)
        val root = post(1).copy(children = listOf(child, sibling), reply_count = 4)
        val nextRoot = post(9).copy(descendant_count = 5)
        val roots = listOf(root, nextRoot)
        val initial = threadRows(roots, { true }) { null }
        assertEquals(Footer(1, 3, listOf(root, child, deep, sibling)), initial[4])
        assertEquals(Footer(9, 0, listOf(nextRoot)), initial.last())
        val saved = mapOf(
            1L to page(child, sibling, post(6), post(7)),
            2L to ReplyPage(listOf(post(8)), "next", true),
            4L to page(),
        )
        val updated = threadRows(roots, { true }, page = saved::get)
        assertEquals(listOf(1L, 2L, 8L, 4L, 6L, 7L, 9L), updated.filterIsInstance<Post>().map { it.item.id })
        assertEquals(Footer(1, 5, listOf(child)), updated[6])
        assertEquals(initial.last(), updated.last())
    }

    @Test fun localOverflowKeepsPreviousSiblingsAndUsesOneLimitPerRoot() {
        val first = post(2).copy(children = (10L..18L).map(::post))
        val a = post(1).copy(children = listOf(first, post(3)))
        val b = post(20).copy(children = (21L..25L).map(::post))
        val rows = threadRows(listOf(a, b), { true }, { ReplyWindow(retained = setOf(2L, 3L, 99L)) }) { null }
        assertEquals(listOf(1L, 2L, 10L, 11L, 12L, 3L, 20L, 21L, 22L, 23L, 24L, 25L),
            rows.filterIsInstance<Post>().map { it.item.id })
        assertEquals(listOf(Footer(1, 5, emptyList(), cachedMore = true), Footer(20, 5, emptyList())),
            rows.filterIsInstance<Footer>())
    }

    @Test fun rootsHavePriorityAndCyclesNeverDuplicatePostsOrFooters() {
        val pages = mapOf(
            1L to page(post(1), post(2), post(2), post(4).copy(html = "旧预览")),
            2L to page(post(3)),
            3L to page(post(2), post(1)),
            4L to page(post(3)),
        )
        val roots = listOf(post(1), post(4), post(4))
        val calls = mutableListOf<Long>()
        val rows = threadRows(roots, { true }) { id -> calls.add(id); pages[id] }
        assertEquals(listOf(1L, 2L, 3L, 4L), calls)
        assertEquals(
            listOf(
                Post(post(1), false), Post(post(2), true), Post(post(3), true, post(2)),
                Footer(1, 2, emptyList()), Post(post(4), false), Footer(4, 0, emptyList()),
            ),
            rows,
        )
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun malformedCopiesCannotStealAnotherRootsChildren() {
        val child = post(3).copy(root_id = 2)
        val sibling = post(4).copy(parent_id = 2)
        val rows = threadRows(listOf(post(1), post(2)), { true }) { id ->
            if (id <= 2) page(child, sibling) else null
        }
        assertEquals(Footer(1, 0, emptyList()), rows[1])
        assertEquals(Footer(2, 2, emptyList()), rows.last())
    }

    @Test fun nullAndInvalidRowsDoNotOccupyAKeyOrIncreaseCounts() {
        val page = Gson().fromJson("""{"items":[null,{},{"id":-1},{"id":1}]}""", CommentPage::class.java)
        val rows = threadRows(page.items.orEmpty(), { true }) { ReplyPage(page.items.orEmpty(), null, false) }
        assertEquals(listOf("post:1", "footer:1"), rows.map { it.key })
        assertEquals(Footer(1, 0, emptyList()), rows.last())
    }

    @Test fun countPrefersAllDescendantsAndFallsBackToUniquePreviewsPlusRemainder() {
        val root = post(1)
        val preview = root.copy(children = listOf(post(2), post(2), post(3), post(1)))
        assertEquals(0, root.threadCount())
        assertEquals(5, root.copy(reply_count = 5).threadCount())
        assertEquals(4, root.copy(more_children = 4).threadCount())
        assertEquals(2, preview.threadCount())
        assertEquals(6, preview.copy(reply_count = 6, more_children = 4).threadCount())
        assertEquals(9, preview.copy(reply_count = 6, descendant_count = 9).threadCount())
        assertEquals(Int.MAX_VALUE, preview.copy(more_children = Int.MAX_VALUE).threadCount())
        assertEquals(0, root.copy(reply_count = -1, more_children = -2).threadCount())
    }

    @Test fun deepConversationDoesNotExhaustCallStack() {
        val depth = 20_000
        val rows = threadRows(listOf(post(1)), { true }) { id -> if (id < depth) page(post(id + 1)) else null }
        assertEquals(depth + 1, rows.size)
        assertEquals("post:$depth", rows[depth - 1].key)
        assertEquals(Footer(1, depth - 1, emptyList()), rows.last())
    }
}
