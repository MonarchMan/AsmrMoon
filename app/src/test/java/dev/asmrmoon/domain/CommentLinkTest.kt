package dev.asmrmoon.domain

import org.junit.Assert.*
import org.junit.Test

/** 编号来自 URL 的片段，查询参数和页面路径都不能伪装成评论锚点。 */
class CommentLinkTest {
    @Test fun anchoredLinkPreservesEscapedResource() {
        val path = "/作者/雨 #2.mp3"
        val url = requireNotNull(commentUrl(path, 42))
        assertTrue(url.endsWith("#comment-42"))
        val target = requireNotNull(resourceTarget(url))
        assertEquals(path, target.item.path)
        assertEquals(42L, target.commentId)
    }

    @Test fun invalidOrUnsafeLinksCannotOpenComments() {
        assertNull(commentUrl("/api/private", 42))
        assertNull(commentUrl("/作者", 0))
        assertNull(resourceTarget("https://asmrmoon.com.invalid/A#comment-42"))
        assertNull(resourceTarget("https://asmrmoon.com/s/public#comment-42"))
        for (suffix in listOf("?comment-42", "#comment-0", "#comment-+1", "#comment-42&x", "#atk-comment-7",
                "#comment-9223372036854775808", "%23comment-42")) {
            assertNull(resourceTarget("https://asmrmoon.com/A$suffix")?.commentId)
        }
    }
}
