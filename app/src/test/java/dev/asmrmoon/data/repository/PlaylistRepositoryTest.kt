package dev.asmrmoon.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 独立的文件和协程作用域验证 DataStore 提交顺序，不依赖设备账号。 */
class PlaylistRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    /** 读坏记录时不改原始值，修改其他歌单也不删除它。 */
    @Test fun malformedRecordDoesNotHideHealthyPlaylists() = runBlocking {
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = io) { File(folder.root, "bad.preferences_pb") }
            val broken = stringPreferencesKey("broken")
            store.edit {
                it[broken] = "["
                it[stringPreferencesKey("ok")] = """["歌单",null,"/a.mp3",42,"/b.mp4"]"""
            }
            val repo = PlaylistRepository(store)
            assertEquals(listOf("/a.mp3", "/b.mp4"), repo.items.first().single().paths)
            repo.create("另一张")
            assertEquals("[", store.data.first()[broken])
        } finally { io.coroutineContext.job.cancelAndJoin() }
    }

    private fun withPlaylist(test: suspend PlaylistRepository.() -> Unit) = runBlocking {
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(folder.root, "music.preferences_pb")
            PlaylistRepository(PreferenceDataStoreFactory.create(scope = io) { file }).test()
        } finally {
            io.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test fun orderedUniquePathsPreserveOtherLists() = withPlaylist {
        val a = create(" 旅行 ", listOf("/a.mp3", "/b.mp4", "/a.mp3"))
        val b = create("睡眠", listOf("/a.mp3"))
        assertEquals("旅行", items.first().single { it.id == a }.name)
        assertEquals(1, add(a, listOf("/a.mp3", "/c.m3u8")))
        move(a, "/c.m3u8", "/a.mp3")
        assertEquals(listOf("/c.m3u8", "/a.mp3", "/b.mp4"), items.first().single { it.id == a }.paths)
        remove(a, "/a.mp3")
        rename(a, "晨光")
        assertEquals(listOf("/c.m3u8", "/b.mp4"), items.first().single { it.name == "晨光" }.paths)
        delete(a)
        assertEquals(b, items.first().single().id)
        assertEquals(listOf("/a.mp3"), items.first().single().paths)
        assertTrue(runCatching { add(a, listOf("/c.mp3")) }.isFailure)
    }

    @Test fun rejectsInvalidListsWithoutLosingExistingItems() = withPlaylist {
        val id = create("Relax")
        assertTrue(runCatching { create(" relax ") }.isFailure)
        assertTrue(runCatching { rename(id, "   ") }.isFailure)
        assertTrue(runCatching { add(id, listOf("/a.mp3", "https://example.org/b.mp3")) }.isFailure)
        assertTrue(runCatching { add(id, listOf("/../x.mp3")) }.isFailure)
        assertTrue(runCatching { add(id, listOf("/目录")) }.isFailure)
        assertTrue(items.first().single().paths.isEmpty())
    }

    @Test fun simultaneousAdditionsMergeTheLatestSnapshot() = withPlaylist {
        val id = create("雨声")
        coroutineScope {
            launch { add(id, listOf("/a.mp3", "/b.mp3")) }
            launch { add(id, listOf("/a.mp3", "/c.mp3")) }
        }
        val paths = items.first().single().paths
        assertEquals(3, paths.size)
        assertEquals(setOf("/a.mp3", "/b.mp3", "/c.mp3"), paths.toSet())
    }
}
