package dev.asmrmoon.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.asmrmoon.model.newDeviceId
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

    /** 混排在创建、追加、重排和移除时均以 ID 去重，不把原件 URI 或伪造的本机 ID 写入歌单。 */
    @Test fun deviceIdsAndSitePathsRoundTripInOrder() = withPlaylist {
        val a = newDeviceId()
        val b = newDeviceId()
        val site = "/作者/雨声.mp3"
        val id = create("午休", listOf(a, site, a))
        assertEquals(listOf(a, site), items.first().single().paths)
        assertEquals(1, add(id, listOf(b, site, a)))
        move(id, b, site)
        for (invalid in listOf("content://provider/track.mp3", "file:///music/a.mp3", "local:fake", a + ".mp3")) {
            assertTrue(runCatching { add(id, listOf(newDeviceId(), invalid)) }.isFailure)
        }
        assertEquals(listOf(a, b, site), items.first().single().paths)
        remove(id, a)
        assertEquals(listOf(b, site), items.first().single().paths)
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

    /** 旧格式没有时间字段，首次编辑前按旧版名称排序，之后即使改名也不打乱手工顺序。 */
    @Test fun legacyOrderSurvivesRenameMoveAndReload() = runBlocking {
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = io) { File(folder.root, "legacy.preferences_pb") }
            store.edit {
                it[stringPreferencesKey("b")] = """["B","/1.wav","/2.wav"]"""
                it[stringPreferencesKey("a")] = """["A"]"""
                it[stringPreferencesKey("old")] = """["我的收藏","/3.wav"]"""
            }
            val repo = PlaylistRepository(store)
            assertEquals(listOf("a", "b", "old"), repo.items.first().map { it.id })
            repo.rename("a", "Z")
            repo.moveList("b", "a")
            repo.move("b", "/2.wav", "/1.wav")
            val new = repo.create("C")
            val loaded = PlaylistRepository(store).items.first()
            assertEquals(listOf("b", "a", "old", new), loaded.map { it.id })
            assertEquals(listOf("a", "b", "old", new), loaded.sortedBy { it.creationIndex }.map { it.id })
            assertEquals(listOf("/2.wav", "/1.wav"), loaded.first().paths)
            assertEquals(listOf("/1.wav", "/2.wav"), loaded.first().added)
            assertEquals(listOf("/3.wav"), loaded.single { it.id == "old" }.paths)
        } finally { io.coroutineContext.job.cancelAndJoin() }
    }

    /** 多目标写入原子提交，重复项保持原位，删除后再加入才更新加入顺序。 */
    @Test fun multiTargetAndBatchRemoval() = withPlaylist {
        assertTrue(runCatching { create("我的收藏") }.isFailure)
        val a = create("A", listOf("/a.wav"))
        val b = create("B")
        val both = setOf(a, b)
        val selection = listOf("/b.wav", "/a.wav", "/b.wav")
        assertEquals(5, addAll(both, selection, "C"))
        assertEquals(0, addAll(both, selection))
        assertEquals(listOf("/a.wav", "/b.wav"), items.first().first().paths)
        assertEquals(listOf("/b.wav", "/a.wav"), items.first().last().paths)
        removeAll(a, setOf("/a.wav"))
        add(a, listOf("/a.wav"))
        assertEquals(listOf("/b.wav", "/a.wav"), items.first().first().added)
        assertTrue(runCatching { addAll(both + "missing", listOf("/c.wav"), "D") }.isFailure)
        assertEquals(3, items.first().size)
        assertTrue(items.first().none { "/c.wav" in it.paths })
        deleteAll(both)
        assertEquals("C", items.first().single().name)
    }
}
