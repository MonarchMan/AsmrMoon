package dev.asmrmoon.data.repository

import org.junit.Assert.assertThrows
import org.junit.Test

/** 明确的游客可下载公开资源；未完成的账号恢复和切换期间不得生成任务。 */
class DownloadOwnerTest {
    @Test fun guestAndVerifiedAccountAreStable() {
        checkDownloadOwner(null, null)
        checkDownloadOwner("user", "user")
    }

    @Test fun unverifiedOrChangedOwnerIsRejected() {
        val pending = "已保存的账号"
        for ((request, current) in listOf(pending to pending, "user" to pending, "user" to "other",
            null to "user", "user" to null)) {
            assertThrows(ExportProblem::class.java) { checkDownloadOwner(request, current) }
        }
    }
}
