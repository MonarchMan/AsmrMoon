package dev.asmrmoon.data.repository

import dev.asmrmoon.data.cache.deviceCoverKey
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import org.junit.Assert.*
import org.junit.Test

/** 设备媒体只依赖原件的标签和版本，不解析站点路径。 */
class DeviceMetadataReaderTest {
    @Test fun rotationIsAppliedExactlyOnce() {
        for (degrees in listOf(90, 270, -90))
            assertEquals(1080 to 1920, deviceSize(1920, 1080, degrees))
        for (degrees in listOf(0, 180, 360, null))
            assertEquals(1920 to 1080, deviceSize(1920, 1080, degrees))
        assertNull(deviceSize(0, 720, 90))
        assertNull(deviceSize(null, 720, null))
        assertNull(deviceSize(1080, -1, 0))
    }

    @Test fun invalidTagsFallBackToFilename() {
        assertNull(deviceTag(null))
        assertNull(deviceTag(" \r\n\u0000  "))
        assertEquals("第 1.2 集", deviceTag("  第 1.2 集\n"))
        assertEquals(512, deviceTag("字".repeat(900))?.length)
    }

    @Test fun coverKeyFollowsContentVersionButNotDisplayName() {
        val metadata = DeviceMetadata("原文件.mp4", revision = 5)
        val source = MediaEntry(newDeviceId(), MediaType.VIDEO, device = metadata)
        val key = deviceCoverKey(source)
        assertFalse(key.contains(metadata.fileName))
        assertEquals(key, deviceCoverKey(source.copy(device = metadata.copy(title = "新标题"))))
        assertNotEquals(key, deviceCoverKey(source.copy(device = metadata.copy(revision = 6))))
        assertNotEquals(key, deviceCoverKey(source.copy(path = newDeviceId())))
    }
}
