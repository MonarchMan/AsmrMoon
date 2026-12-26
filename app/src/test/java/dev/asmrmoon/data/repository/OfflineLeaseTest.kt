package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.Publication
import dev.asmrmoon.data.local.PublicationJournal
import dev.asmrmoon.data.local.entity.Offline
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InterruptedIOException

/** 同一路径允许同时存在多个媒体源及多个文件版本。 */
class OfflineLeaseTest {
    @get:Rule val home = TemporaryFolder()
    private val old = Offline("/a.mp4", "content://fixture/1", "a.mp4", 5, 6, "", "")
    private val next = old.copy(uri = "content://fixture/2")

    @Test fun onlyLastReaderReclaimsRetiredFile() {
        val versions = OfflineVersions()
        versions.acquire(old)
        versions.acquire(old)
        assertTrue(versions.retire(old))
        versions.acquire(next)
        assertFalse(versions.release(old))
        assertEquals(2, versions.inUse().size)
        assertTrue(versions.release(old))
        assertFalse(versions.release(old))
        assertEquals(listOf(next), versions.inUse())
        assertFalse(versions.release(next))
    }

    @Test fun closeRacingWithOpenDoesNotLeakOrRebind() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var released = 0
        coroutineScope {
            val lease = OfflineLease(this, Mutex(), {
                entered.complete(Unit)
                resume.await()
                old
            }, { released++ })
            val reader = async { runCatching { lease.find(old.path) }.exceptionOrNull() }
            entered.await()
            lease.close()
            lease.close()
            resume.complete(Unit)
            assertTrue(reader.await() is InterruptedIOException)
        }
        assertEquals(1, released)
    }

    @Test fun repeatedReadsKeepOriginalFileAndNetworkMiss() = runBlocking {
        var indexed: Offline? = null
        val gate = Mutex()
        fun open() = OfflineLease(this, gate, { indexed }, {})
        val online = open()
        assertNull(online.find(old.path))
        indexed = old
        val local = open()
        assertEquals(old, local.find(old.path))
        indexed = next
        assertNull(online.find(old.path))
        assertEquals(old, local.find(old.path))
        online.close()
        local.close()
    }

    @Test fun damagedVersionIsCheckedOnlyOnceAndReleasedAfterFallback() = runBlocking {
        var checks = 0
        var releases = 0
        coroutineScope {
            val source = OfflineLease(this, Mutex(), { old }, { releases++ }, { checks++; false })
            repeat(4) { assertNull(source.find(old.path)) }
            source.close()
        }
        assertEquals(1, checks)
        assertEquals(1, releases)
    }

    @Test fun restartSeparatesRetiredFilesFromUncommittedPublications() {
        val journal = PublicationJournal(home.root)
        val record = Publication("update", next, old)
        journal.prepare(record)
        assertTrue(journal.defer(record))
        val cold = PublicationJournal(home.root)
        assertTrue(cold.entries().isEmpty())
        assertEquals(record, cold.read(cold.retired().single()))
        assertNull(cold.read(cold.retired().single().copyTo(cold.retiredMarker(next))))
    }
}
