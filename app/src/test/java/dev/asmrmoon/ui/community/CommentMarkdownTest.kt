package dev.asmrmoon.ui.community

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

/** 撰写只改动选区，预览只产生文本和样式，不能创建跳转动作。 */
class CommentMarkdownTest {
    @Test fun formatHonorsReversedRangesAndCursor() {
        val bold = TextFieldValue("甲乙丙", TextRange(2, 1)).formatComment(CommentFormat.BOLD)
        assertEquals("甲**乙**丙", bold.text)
        assertEquals(TextRange(3, 4), bold.selection)
        val empty = TextFieldValue("甲乙", TextRange(1)).formatComment(CommentFormat.CODE)
        assertEquals("甲``乙", empty.text)
        assertEquals(TextRange(2), empty.selection)
    }

    @Test fun quoteAndListDoNotChangeTheUnselectedLine() {
        val input = TextFieldValue("甲乙\n丙\n丁", TextRange(1, 5))
        assertEquals("> 甲乙\n> 丙\n丁", input.formatComment(CommentFormat.QUOTE).text)
        assertEquals("- 甲乙\n- 丙\n丁", input.formatComment(CommentFormat.LIST).text)
        val code = TextFieldValue("**甲**\n乙", TextRange(0, 7)).formatComment(CommentFormat.CODE)
        assertEquals("**甲**\n乙", previewComment(code.text).text)
    }

    @Test fun linkToolSelectsTheEditablePart() {
        val sample = "https://example.invalid/file"
        val link = TextFieldValue(sample, TextRange(0, sample.length)).formatComment(CommentFormat.LINK)
        assertEquals("[链接文字]($sample)", link.text)
        assertEquals("链接文字", link.text.substring(link.selection.min, link.selection.max))
        val nested = sample + "(a)"
        val encoded = TextFieldValue(nested, TextRange(0, nested.length)).formatComment(CommentFormat.LINK)
        assertEquals("链接文字", previewComment(encoded.text).text)
        val title = TextFieldValue("标题", TextRange(0, 2)).formatComment(CommentFormat.LINK)
        assertEquals("[标题](https://)", title.text)
        assertEquals("https://", title.text.substring(title.selection.min, title.selection.max))
    }

    @Test fun localPreviewNeverFollowsLinksOrRemoteImages() {
        val preview = previewComment("**粗体** *斜体* ~~线~~ `代码` [文字](javascript:test) ![](https://example.invalid/i)")
        assertEquals("粗体 斜体 线 代码 文字 ［图片］", preview.text)
        assertEquals(FontWeight.Bold, preview.spanStyles.first().item.fontWeight)
        assertTrue(preview.getLinkAnnotations(0, preview.length).isEmpty())
        assertEquals("• 甲\n│ 乙", previewComment("- 甲\n> 乙").text)
        assertEquals("<script>raw</script>", previewComment("<script>raw</script>").text)
        assertTrue(previewComment("[".repeat(20_000)).length < 12_100)
    }
}
