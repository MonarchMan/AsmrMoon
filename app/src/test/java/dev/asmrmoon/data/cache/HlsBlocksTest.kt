package dev.asmrmoon.data.cache

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

/** 只将站点已授权版本中明确引用的点播媒体段交给缓存。 */
class HlsBlocksTest {
    private val index = HlsBlocks()
    private val base = "https://cdn.example/v/list.m3u8"
    private val media = "https://cdn.example/v/part.ts".toHttpUrl()

    @Test fun separatesVariantsAndUsers() {
        index.register("alice", "v1", base, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=10\nchild.m3u8")
        assertTrue(index.find("alice", media.resolve("child.m3u8")!!)!!.playlist)
        index.register("alice", "v1", base,
            "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:5,\npart.ts\n#EXT-X-ENDLIST")
        assertFalse(index.find("alice", media)!!.playlist)
        assertEquals("v1", index.find("alice", media.resolve("init.mp4")!!)!!.version)
        assertNull(index.find("bob", media))
        assertNull(index.find("alice", media.resolve("part.ts?quality=2")!!))
        assertNotEquals(segmentKey("v1", media), segmentKey("v2", media))
        index.clear()
        assertNull(index.find("alice", media))
    }

    @Test fun liveAndEncryptedPlaylistsAreExcluded() {
        index.register(null, "v1", base, "#EXTM3U\n#EXTINF:5,\npart.ts")
        assertNull(index.find(null, media))
        index.register(null, "v1", base,
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:5,\npart.ts\n#EXT-X-ENDLIST")
        assertNull(index.find(null, media))
        assertNull(index.find(null, media.resolve("key")!!))
    }
}
