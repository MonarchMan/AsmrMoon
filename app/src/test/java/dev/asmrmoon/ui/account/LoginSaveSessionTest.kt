package dev.asmrmoon.ui.account

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 只验证两种保存途径的互斥和页面归属，不创建真实凭据。 */
class LoginSaveSessionTest {
    private val events = mutableListOf<String>()
    private val session = LoginSaveSession({ events += "commit" }, { events += "cancel" })

    @Test fun confirmedAndCancelledSavesNeverAskAutofillAgain() = runBlocking {
        for (dismiss in listOf(false, true)) {
            session.setActive(true)
            session.save {
                events += "request"
                if (dismiss) throw CreateCredentialCancellationException()
            }
            session.save { error("不能重复保存") }
            session.setActive(false)
        }
        assertEquals(listOf("request", "cancel", "request", "cancel"), events)
    }

    @Test fun onlyMissingSupportFallsBackToAutofill() = runBlocking {
        session.setActive(true)
        session.save(null)
        for (failure in listOf(CreateCredentialUnsupportedException(), CreateCredentialNoCreateOptionException(),
            CreateCredentialProviderConfigurationException())) {
            session.setActive(false)
            session.setActive(true)
            session.save { throw failure }
        }
        session.setActive(false)
        assertEquals(List(4) { "commit" }, events)
    }

    @Test fun failureIsReportedWithoutStartingASecondSave() = runBlocking {
        session.setActive(true)
        val result = runCatching { session.save { throw CreateCredentialUnknownException() } }
        assertTrue(result.exceptionOrNull() is CreateCredentialUnknownException)
        session.setActive(false)
        assertEquals(listOf("cancel"), events)
    }

    @Test fun previewDoesNotTouchAnotherPageAndLeavingAbandonsUnverifiedInput() = runBlocking {
        session.setActive(false)
        session.save(null)
        assertTrue(events.isEmpty())
        session.setActive(true)
        session.setActive(false)
        session.setActive(false)
        session.save(null)
        assertEquals(listOf("cancel"), events)
    }

    @Test fun lateResultCannotSubmitAReopenedForm() = runBlocking {
        session.setActive(true)
        session.save {
            session.setActive(false)
            session.setActive(true)
            throw CreateCredentialUnsupportedException()
        }
        assertEquals(listOf("cancel"), events)
        session.save(null)
        assertEquals(listOf("cancel", "commit"), events)
    }
}
