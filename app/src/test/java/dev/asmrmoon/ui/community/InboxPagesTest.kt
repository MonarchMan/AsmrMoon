package dev.asmrmoon.ui.community

import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import dev.asmrmoon.data.repository.*
import org.junit.Assert.*
import org.junit.Test

/** 消息状态只采用本次请求和站点确认的变更，覆盖重试、切页和已读。 */
class InboxPagesTest {
    private val first = Notice(JsonPrimitive(1), "reply", false, null, null, null, null, null, null)
    private val second = first.copy(id = JsonPrimitive(2))
    private val start = InboxPage(listOf(first), "p2")

    @Test fun returningFromCommentKeepsCompletedPageAndReadState() {
        val session = InboxSession("listener")
        val pages = session.pages
        pages.loaded(pages.request, start)
        pages.more()
        val request = pages.request
        pages.loaded(request, InboxPage(listOf(second), "p3"))
        pages.marked(ReadTarget.One(second.id))

        // 重建消息界面时读到原有页，已完成的请求不能重复覆盖已读结果。
        val returned = session.pages
        assertSame(pages, returned)
        assertFalse(returned.loading)
        returned.loaded(request, start)
        returned.failed(request, "旧错误")
        assertEquals(listOf(first, second.copy(read = true)), returned.rows)
        assertNull(returned.error)
        returned.more()
        assertEquals("p3", returned.request.cursor)
    }

    @Test fun unreadFilterSurvivesReturnButDoesNotLeakToNextSession() {
        val session = InboxSession("listener")
        session.select(true)
        val unread = session.pages
        unread.loaded(unread.request, start.copy(items = listOf(first, second)))
        unread.marked(ReadTarget.One(first.id))
        session.select(true)
        assertSame(unread, session.pages)
        assertTrue(session.pages.onlyUnread)
        assertEquals(listOf(second), session.pages.rows)
        assertFalse(session.pages.loading)
        for (fresh in listOf(InboxSession("listener"), InboxSession("other"))) {
            assertFalse(fresh.pages.onlyUnread)
            assertTrue(fresh.pages.rows.isEmpty())
            assertTrue(fresh.pages.loading)
        }
        session.select(false)
        assertNotSame(unread, session.pages)
        assertNull(session.pages.request.cursor)
        assertTrue(session.pages.loading)
    }

    @Test fun pagingFailureWaitsForRetryAndOldCallbacksCannotEraseNewState() {
        val pages = InboxPages(false)
        pages.loaded(pages.request, start)
        pages.more()
        val failed = pages.request
        pages.failed(failed, "翻页失败")
        assertFalse(pages.loading)
        assertEquals("翻页失败", pages.error)
        assertEquals(listOf(first), pages.rows)
        pages.more()
        assertTrue(pages.loading)
        assertEquals("p2", pages.request.cursor)
        assertNull(pages.error)
        val pending = pages.request
        pages.refresh()
        pages.failed(pending, "旧错误")
        assertTrue(pages.loading)
        assertNull(pages.error)
        pages.loaded(pages.request, InboxPage(listOf(second), null))
        assertEquals(listOf(second), pages.rows)
    }

    @Test fun retryHasNewIdentityAndKeepsCursorAndExistingRecords() {
        val pages = InboxPages(false)
        pages.loaded(pages.request, start)
        pages.more()
        val failed = pages.request
        pages.more()
        assertNotEquals(failed, pages.request)
        assertEquals("p2", pages.request.cursor)
        pages.loaded(failed, InboxPage(emptyList(), null))
        assertTrue(pages.hasMore)
        assertEquals(listOf(first), pages.rows)
        pages.loaded(pages.request, InboxPage(listOf(first, second), null))
        assertEquals(listOf(first, second), pages.rows)
        assertFalse(pages.hasMore)
        pages.refresh()
        assertNull(pages.request.cursor)
        pages.loaded(pages.request, InboxPage(listOf(second), null))
        assertEquals(listOf(second), pages.rows)
    }

    @Test fun lastVisibleUnreadAdvancesOnceButReadAllClearsCursor() {
        val pages = InboxPages(true)
        pages.loaded(pages.request, start)
        pages.marked(ReadTarget.One(first.id))
        assertTrue(pages.rows.isEmpty())
        assertTrue(pages.hasMore)
        assertTrue(pages.loading)
        assertEquals("p2", pages.request.cursor)
        pages.loaded(pages.request, InboxPage(listOf(second), "p3"))
        val previous = pages.request
        pages.marked(ReadTarget.All)
        assertSame(previous, pages.request)
        assertTrue(pages.rows.isEmpty())
        assertFalse(pages.hasMore)
        assertFalse(pages.loading)
    }

    @Test fun readActionsKeepEntriesAndCursorInAllMode() {
        val pages = InboxPages(false)
        pages.loaded(pages.request, start.copy(items = listOf(first, second)))
        pages.marked(ReadTarget.One(first.id))
        assertEquals(listOf(true, false), pages.rows.map { it.read })
        pages.marked(ReadTarget.All)
        assertEquals(listOf(true, true), pages.rows.map { it.read })
        assertTrue(pages.hasMore)
    }

    @Test fun savedPreferencesSurviveProfileReuseWithoutChangingTheOriginal() {
        val profile = JsonParser.parseString("""
            {"user":{"is_admin":true},"settings":{"notify":{"mention":true,"reply":false,"other":true}}}
        """).asJsonObject
        val updated = profile.withNotificationPreferences(mapOf("reply" to true, "other" to false))
        val notify = updated.child("settings")!!.child("notify")!!
        assertEquals(mapOf("mention" to true, "reply" to true), notify.preferences())
        assertTrue(notify["other"].asBoolean)
        assertTrue(Feed.RECENT in communityFeeds(updated))
        assertFalse(profile.child("settings")!!.child("notify")!!["reply"].asBoolean)
    }
}
