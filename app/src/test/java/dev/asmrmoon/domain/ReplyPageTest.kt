package dev.asmrmoon.domain

import com.google.gson.Gson
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.ReplyTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 模拟带有楼内预览的响应，保证分页只操作本层回复。 */
class ReplyPageTest {
    private val root = Comment(7, null, null, 0, null, null, 0, 0, 0)
    private val child = root.copy(id = 8, parent_id = 7)

    @Test fun directCountExcludesGrandchildren() {
        val parent = Gson().fromJson(
            """{"id":7,"reply_count":1,"descendant_count":4,"children":[
                {"id":8,"parent_id":7,"root_id":7,"depth":1,"reply_count":3,"more_children":3,
                 "reply_to":{"id":7,"name":"原作者"}}]}""",
            Comment::class.java,
        )
        val preview = ReplyPage.preview(parent)
        assertEquals(4, parent.descendant_count)
        assertFalse(preview.hasMore)
        val row = preview.rows.single()
        assertEquals(7L, row.parent_id)
        assertEquals(7L, row.root_id)
        assertEquals(1, row.depth)
        assertEquals(ReplyTarget(7, "原作者"), row.reply_to)
        assertEquals(3, row.more_children)
        assertTrue(ReplyPage.preview(row).hasMore)
    }

    @Test fun previewCanStartAtFirstPageAndMergeDuplicatesWithoutMovingRows() {
        val nextChild = child.copy(id = 9)
        val preview = ReplyPage.preview(root.copy(reply_count = 3, children = listOf(child, child, nextChild)))
        assertTrue(preview.hasMore)
        assertNull(preview.next)
        val updated = child.copy(up = 4)
        val first = preview.merge(root.id, CommentPage(listOf(nextChild, updated, updated), "p2"))
        assertEquals(listOf(updated, nextChild), first.rows)
        assertEquals("p2", first.next)
        assertTrue(first.hasMore)
        val last = first.merge(root.id, CommentPage(listOf(nextChild, child.copy(id = 10)), null))
        assertEquals(listOf(8L, 9L, 10L), last.rows.map { it.id })
        assertFalse(last.hasMore)
    }

    @Test fun missingParentIsCompatibleButOtherFloorsAndInvalidIdsAreExcluded() {
        val legacy = root.copy(id = 9)
        val rows = listOf(root, child, child.copy(id = 0), child.copy(id = 10, parent_id = 8), legacy)
        val preview = ReplyPage.preview(root.copy(children = rows, more_children = 1))
        assertEquals(listOf(child, legacy), preview.rows)
        assertTrue(preview.hasMore)
        val merged = preview.merge(root.id, CommentPage(rows, "  "))
        assertEquals(preview.rows, merged.rows)
        assertFalse(merged.hasMore)
    }

    @Test fun stopOnRepeatedOrCyclicCursor() {
        val first = ReplyPage.preview(root).merge(root.id, CommentPage(listOf(child), "a"))
        assertFalse(first.merge(root.id, CommentPage(null, "a")).hasMore)
        val second = first.merge(root.id, CommentPage(null, "b"))
        val third = second.merge(root.id, CommentPage(null, "a"))
        assertEquals(listOf(child), third.rows)
        assertFalse(third.hasMore)
        assertNull(third.next)
    }
}
