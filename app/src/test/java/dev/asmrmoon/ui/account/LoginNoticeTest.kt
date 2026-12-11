package dev.asmrmoon.ui.account

import dev.asmrmoon.data.remote.SiteError
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class LoginNoticeTest {
    @Test fun onlyCodeChallengeRequestsSecondStep() {
        assertTrue(loginNotice(SiteError(402)).needsCode)
        listOf(400, 401, 403, 429, 500).forEach {
            assertFalse(loginNotice(SiteError(it)).needsCode)
        }
    }

    @Test fun credentialsAndConnectionFailuresGiveDifferentGuidance() {
        assertTrue(loginNotice(SiteError(400, "username or password is incorrect")).message.contains("用户名或密码"))
        assertTrue(loginNotice(IOException()).message.contains("网络"))
        assertTrue(loginNotice(SiteError(429)).message.contains("稍后"))
    }

    @Test fun unexpectedResponseDoesNotExposeServerDetails() {
        assertFalse(loginNotice(SiteError(500, "private diagnostic")).message.contains("private diagnostic"))
    }
}
