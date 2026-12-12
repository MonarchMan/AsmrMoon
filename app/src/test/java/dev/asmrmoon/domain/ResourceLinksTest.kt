package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.detail.contentBlocks
import dev.asmrmoon.ui.detail.contentUrl
import org.junit.Assert.*
import org.junit.Test

/** 外部输入只解析公开页面和资源路径，禁止转发签名和脚本。 */
class ResourceLinksTest {
    @Test fun roundTripAndIgnoreParameters() {
        val path = "/中文/空间 #1/雨?.mp3"
        val url = requireNotNull(resourceUrl(path))
        val row = requireNotNull(resourceFromLink("$url?sign=ignored#comment"))
        assertEquals(path, row.path)
        assertEquals(MediaType.AUDIO, row.kind)
        assertEquals(MediaType.FOLDER, resourceFromLink("https://asmrmoon.com/A/")?.kind)
    }
    @Test fun blockUnsafeLinks() {
        for (path in listOf("api/me", "d/test", "@login", "a/%2e%2e/x", "x/%2F", "x/%00a"))
            assertNull(resourceFromLink("https://asmrmoon.com/$path"))
        assertNull(resourceFromLink("https://asmrmoon.com.invalid/name"))
        assertNull(contentUrl("/a/b", "javascript:alert(1)"))
        assertNull(contentUrl("/a/b", "https://user@example.org/"))
    }
    @Test fun relativeImagesAndMarkdown() {
        assertEquals("https://asmrmoon.com/a/cover.jpg", contentUrl("/a/", "cover.jpg").toString())
        val blocks = contentBlocks("<h2>标题</h2>**文字** ![图片](cover.jpg)<script>secret</script>")
        assertEquals("## 标题", blocks[0].text)
        assertEquals("**文字**", blocks[1].text)
        assertEquals("cover.jpg", blocks[2].source)
        assertEquals(3, blocks.size)
    }
}
