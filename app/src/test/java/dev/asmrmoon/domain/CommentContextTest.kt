package dev.asmrmoon.domain

import com.google.gson.Gson
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.data.remote.dto.ThreadContext
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.ReplyTarget
import org.junit.Assert.*
import org.junit.Test

/** 只有完整且可归属的链才能供楼内定位，定位补充的数据不替代正常分页。 */
class CommentContextTest {
    private val root = Comment(1, null, null, 2, null, null, 0, 0, 0, root_id = 1)
    private val parent = root.copy(id = 2, parent_id = 1, depth = 1, reply_to = ReplyTarget(1, "楼主"))
    private val focus = parent.copy(id = 3, parent_id = 2, depth = 2, reply_to = ReplyTarget(2, "上层"))

    private fun chain(vararg ancestors: Comment, target: Comment = focus) =
        commentChain(ThreadContext(ancestors.toList(), target, null), target.id)

    @Test fun validChainsIncludeFocusExactlyOnceAndSupportLegacyRows() {
        assertEquals(listOf(root, parent, focus), chain(root, parent))
        assertEquals(listOf(root), commentChain(ThreadContext(null, root, null), 1))
        val legacy = Gson().fromJson(
            """{"ancestors":[{"id":1},{"id":2}],"focus":{"id":3}}""", ThreadContext::class.java,
        )
        assertEquals(listOf(1L, 2L, 3L), commentChain(legacy, 3)?.map { it.id })
    }

    @Test fun missingFocusInvalidIdsAndCyclesCannotBeLocated() {
        assertNull(commentChain(ThreadContext(listOf(root), null, null), 2))
        assertNull(commentChain(ThreadContext(null, root, null), 4))
        assertNull(chain(target = root.copy(id = 0, root_id = null)))
        assertNull(chain(root.copy(id = -1, root_id = null), parent))
        val bare = root.copy(root_id = null)
        assertNull(chain(bare, bare, target = bare.copy(id = 3)))
        assertNull(chain(bare, target = bare))
    }

    @Test fun explicitRelationshipsMustAgreeWithEveryLevel() {
        assertNull(chain(parent, root))
        assertNull(chain(root, parent.copy(parent_id = 42)))
        assertNull(chain(root, parent.copy(reply_to = ReplyTarget(42, null))))
        assertNull(chain(root, parent.copy(root_id = 42)))
        assertNull(chain(root, parent, target = focus.copy(depth = 1)))
        assertNull(chain(root, parent, target = focus.copy(depth = -1)))
        assertNull(chain(root, parent, target = focus.copy(parent_id = 1)))
        assertNull(chain(root, parent, target = focus.copy(root_id = 2)))
    }

    @Test fun truncatedAncestryNeverTurnsAReplyIntoARoot() {
        assertNull(chain(parent))
        assertNull(chain(root))
        assertNull(chain(target = parent))
        assertNull(chain(target = root.copy(parent_id = 42)))
        assertNull(chain(target = root.copy(reply_to = ReplyTarget(42, null))))
        assertNull(chain(target = root.copy(root_id = 42)))
        assertNull(chain(target = root.copy(depth = 1)))
        val broken = Gson().fromJson(
            """{"ancestors":[{"id":1},null],"focus":{"id":3}}""", ThreadContext::class.java,
        )
        assertNull(commentChain(broken, 3))
    }

    @Test fun existingRowsKeepContentOrderAndPagingHistory() {
        val rich = focus.copy(html = "已读正文", up = 7, my_vote = 1)
        val first = focus.copy(id = 4)
        val page = ReplyPage.preview(parent)
            .merge(2, CommentPage(listOf(first), "a"))
            .merge(2, CommentPage(listOf(rich), "b"))
        val result = page.withContext(parent, focus)
        assertSame(page, result)
        assertSame(rich, result.rows.last())
        assertEquals("b", result.next)
        assertTrue(result.hasMore)
        val inserted = result.withContext(parent, focus.copy(id = 5))
        assertEquals(listOf(5L, 4L, 3L), inserted.rows.map { it.id })
        assertEquals("b", inserted.next)
        // 补入上下文后仍要拦截已读游标，避免回到之前的分页。
        assertFalse(inserted.merge(2, CommentPage(null, "a")).hasMore)
    }

    @Test fun missingFocusIsPrependedWithoutLosingUnloadedSiblings() {
        val page = ReplyPage(emptyList(), null, false).withContext(parent, focus)
        assertEquals(listOf(focus), page.rows)
        assertTrue(page.hasMore)
        assertNull(page.next)
        val sibling = focus.copy(id = 4)
        val merged = page.merge(parent.id, CommentPage(listOf(sibling, focus), null))
        assertEquals(listOf(focus, sibling), merged.rows)
        assertFalse(merged.hasMore)
        val sole = parent.copy(reply_count = 1)
        assertFalse(ReplyPage.preview(sole).withContext(sole, focus).hasMore)
        val unknown = parent.copy(reply_count = 0)
        assertTrue(ReplyPage.preview(unknown).withContext(unknown, focus).hasMore)
    }
}
