package dev.asmrmoon.model

import org.junit.Assert.*
import org.junit.Test

/** 文件名、元数据和站点路径均无法冒充本机授权标识。 */
class DeviceMediaTest {
    @Test fun deviceIdentityIsIndependentOfFileName() {
        val id = newDeviceId()
        val item = MediaEntry(id, MediaType.AUDIO, device = DeviceMetadata("同名.m4a", "第 1.2 集"))
        assertEquals(MediaOrigin.DEVICE, item.origin)
        assertEquals("第 1.2 集", item.title)
        assertEquals("同名", item.copy(device = DeviceMetadata("同名.mp3")).title)
        assertNotEquals(id, newDeviceId())
        for (invalid in listOf("/$id", "$id.mp4", "local:1-1-1-1-1", "content://example/audio.mp3")) {
            assertFalse(isDeviceId(invalid))
        }
        assertEquals(MediaOrigin.SITE, MediaEntry("/作品/同名.m4a", MediaType.AUDIO).origin)
    }
}
