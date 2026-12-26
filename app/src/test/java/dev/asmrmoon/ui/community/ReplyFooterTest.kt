package dev.asmrmoon.ui.community

import dev.asmrmoon.domain.ReplyPage
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.model.Comment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 楼尾与最后一条回复共用同一判定，底部圆角只能出现一次。 */
class ReplyFooterTest {
    private val root = Comment(1, null, null, 0, null, null, 0, 0, 0)
    private val branch = Branch(ReplyPage.preview(root), expanded = true)
    private val footer = ThreadRow.Footer(root.id, 1, emptyList())

    @Test fun onlyFinishedShortThreadsEndAtLastReply() {
        for (count in 1..4) assertFalse(footer.copy(visible = count).isVisible(branch))
        assertTrue(footer.copy(visible = 0).isVisible(branch))
        assertTrue(footer.copy(visible = 5).isVisible(branch))
    }

    @Test fun shortThreadKeepsFooterDuringPagingAndRetry() {
        assertTrue(footer.copy(pending = listOf(root)).isVisible(branch))
        assertTrue(footer.isVisible(branch.copy(request = Any())))
        assertTrue(footer.isVisible(branch.copy(error = "加载失败")))
        assertFalse(footer.isVisible(null))
    }
}
