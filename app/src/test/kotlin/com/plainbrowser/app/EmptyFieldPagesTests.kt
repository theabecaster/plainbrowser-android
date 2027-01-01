package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.storage.EmptyFieldContent
import com.plainbrowser.core.storage.KeptPage
import com.plainbrowser.ui.shell.SearchRow
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

internal fun kept(name: String) = KeptPage("https://$name.example/", null)

internal fun SearchRow.said() = when (this) {
    is SearchRow.Hint -> if (isPrivate) "private hint" else "hint"
    is SearchRow.Closed -> "closed $title $count"
    is SearchRow.Suggested -> (suggestion as AddressBarSuggestion.Page).run { url.removePrefix("https://").removeSuffix(".example/") + if (isSaved) " unread" else "" }
    else -> toString()
}

/** A profile's database that the test writes. */
internal class EmptyFieldStub : EmptyFieldReads {
    var content: EmptyFieldContent? = EmptyFieldContent.Empty
    /** Holds each read until it is open. What is read was there when it began. */
    var gate: CompletableDeferred<Unit>? = null
    var fails = false
    val asked = ArrayList<ProfileID>()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val deletes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var ends = false

    fun changed() { val _ = changes.tryEmit(Unit) }
    fun deleted() { val _ = deletes.tryEmit(Unit) }

    override suspend fun content(profile: ProfileID): EmptyFieldContent? {
        asked += profile
        val found = content
        gate?.await()
        if (fails) error("no file")
        return found
    }
    override fun changes(profile: ProfileID): Flow<Unit> = if (ends) flow { } else changes.onStart { emit(Unit) }
    override fun deletes(profile: ProfileID): Flow<Unit> = deletes
}

class EmptyFieldPagesTests {
    private val reads = EmptyFieldStub()
    private val pages = EmptyFieldPages(CoroutineScope(Dispatchers.Unconfined), reads)
    private val me = Profile.defaultID
    private fun holds(vararg recent: String, favorites: List<String> = emptyList()) { reads.content = EmptyFieldContent(favorites.map(::kept), recent.map(::kept), emptyList()) }
    private val recent get() = pages.of(me).content?.recent?.map { it.url.removePrefix("https://").removeSuffix(".example/") }

    @Test fun aProfileIsReadOnceAndAgainAfterEachChange() {
        holds("a")
        assertEquals(listOf("a"), recent)
        val _ = pages.of(me)
        assertEquals(1, reads.asked.size)
        holds("b", "a")
        reads.changed()
        assertEquals(listOf("b", "a"), recent)
    }

    @Test fun aVisitLeadsBeforeItIsWritten() {
        holds("a", "b", "c", "d", "e")
        val _ = pages.of(me)
        pages.visited(me, "https://x.example/", "X")
        assertEquals(listOf("x", "a", "b", "c", "d", "e"), recent)
        pages.visited(me, "https://www.b.example", null)
        assertEquals(listOf("www.b.example", "x", "a", "c", "d", "e"), recent)
    }

    @Test fun aVisitKeepsTheNameThatWasKnown() {
        reads.content = EmptyFieldContent(emptyList(), listOf(KeptPage("https://a.example/", "A")), emptyList())
        val _ = pages.of(me)
        pages.visited(me, "https://a.example/", "")
        assertEquals("A", pages.of(me).content!!.recent.single().title)
    }

    @Test fun aFavoriteIsInOnePlaceOnly() {
        holds("a", favorites = listOf("f"))
        val _ = pages.of(me)
        pages.visited(me, "https://f.example/", "F")
        assertEquals(listOf("a"), recent)
    }

    /** What was read is older than the visit: it is read again. */
    @Test fun aReadThatBeganBeforeAVisitDoesNotReplaceIt() {
        holds("a")
        val _ = pages.of(me)
        val first = CompletableDeferred<Unit>()
        reads.gate = first
        reads.changed()
        pages.visited(me, "https://x.example/", null)
        holds("x", "a")
        reads.gate = null
        first.complete(Unit)
        assertEquals(listOf("x", "a"), recent)
        assertEquals(3, reads.asked.size)
    }

    @Test fun whatIsDeletedIsGoneBeforeAnythingIsReadAgain() {
        holds("a", favorites = listOf("f"))
        val told = ArrayList<Boolean>()
        val leave = pages.of(me).observe { told += pages.of(me).isPart }
        val old = CompletableDeferred<Unit>()
        reads.gate = old
        reads.changed()
        reads.deleted()
        assertEquals(emptyList<String>(), recent)
        assertEquals(listOf(true), told)
        holds("b", favorites = listOf("f"))
        reads.gate = null
        old.complete(Unit)
        assertEquals("nothing of the read before it", listOf("b"), recent)
        assertEquals(listOf(true, false), told)
        leave()
        reads.deleted()
        assertEquals(2, told.size)
    }

    @Test fun aDatabaseThatCannotBeReadIsEmptyAndLosesNothing() {
        reads.fails = true
        assertEquals(EmptyFieldContent.Empty, pages.of(me).content)
        reads.fails = false
        holds("a")
        assertEquals("the next opening reads again, though nothing has changed", listOf("a"), recent)
        reads.fails = true
        holds("b", "a")
        reads.changed()
        assertEquals(listOf("a"), pages.of(me).content!!.recent.map { it.url.removePrefix("https://").removeSuffix(".example/") })
        reads.fails = false
        assertEquals(listOf("b", "a"), recent)
        val asked = reads.asked.size
        val _ = pages.of(me)
        assertEquals("and only after one that failed", asked, reads.asked.size)
    }

    /** What a page tells may be refused by the database: what stands there is newer than what could be read. */
    @Test fun aReadThatFailsLeavesTheVisitThatIsNotWritten() {
        holds("a")
        val _ = pages.of(me)
        pages.visited(me, "https://x.example/", null)
        reads.fails = true
        reads.changed()
        assertEquals(listOf("x", "a"), pages.of(me).content!!.recent.map { it.url.removePrefix("https://").removeSuffix(".example/") })
    }

    @Test fun aLateTitleNamesAPageThatIsThereAndBringsNoneBack() {
        holds("a", "b")
        val _ = pages.of(me)
        pages.named(me, "https://b.example/", "B")
        assertEquals("in its place", listOf(null, "B"), pages.of(me).content!!.recent.map { it.title })
        holds("b")
        reads.deleted()
        pages.named(me, "https://a.example/", "A")
        assertEquals(listOf("b"), recent)
    }

    @Test fun visitsThatAreNotWrittenAreAReadThatFails() {
        val real = EmptyFieldOfProfile({ false }) { error("nothing is read then") }
        assertEquals("visits are not written", runBlocking { try { real.content(me); null } catch (failed: IllegalStateException) { failed.message } })
    }

    @Test fun aProfileThatIsGoneIsEmptyAndAskedAgainAtTheNextOpening() {
        reads.ends = true
        reads.content = null
        assertEquals(EmptyFieldContent.Empty, pages.of(me).content)
        reads.ends = false
        holds("a")
        assertEquals(listOf("a"), recent)
    }

    @Test fun eachProfileHasItsOwn() {
        holds("a")
        val mine = pages.of(me)
        holds("b")
        val other = UUID.randomUUID()
        assertEquals("https://b.example/", pages.of(other).content!!.recent.single().url)
        pages.visited(other, "https://x.example/", null)
        assertEquals(listOf("a"), recent)
        assertSame(mine, pages.of(me))
    }

    @Test fun aVisitOfAProfileThatNobodyAskedForReadsNothing() {
        pages.visited(me, "https://x.example/", null)
        assertEquals(0, reads.asked.size)
    }

    // The rows.

    private val tab = SearchRow.Closed(UUID.randomUUID(), "https://c.example/", "C", 1)
    private fun rows(content: EmptyFieldContent, page: String? = null, isPrivate: Boolean = false, closed: List<SearchRow.Closed> = emptyList()) = emptyFieldRows(content, page, isPrivate, closed).map { it.said() }
    private fun content(favorites: List<String> = emptyList(), recent: List<String> = emptyList(), unread: List<String> = emptyList()) = EmptyFieldContent(favorites.map(::kept), recent.map(::kept), unread.map(::kept))

    @Test fun unreadThenRecentThenClosed() {
        assertEquals(listOf("u unread", "a", "b", "d", "e", "closed C 1"), rows(content(recent = listOf("a", "b", "d", "e", "g"), unread = listOf("u")), closed = listOf(tab)))
    }

    /** As the iPhone: a favorite may be unread too, and two closes may be of one page. */
    @Test fun noRecentPageStandsAnywhereElse() {
        val content = content(recent = listOf("p", "u", "c", "a"), unread = listOf("u", "p"))
        assertEquals(listOf("u unread", "a", "closed C 1"), rows(content, page = "https://www.p.example#top", closed = listOf(tab)))
        assertEquals(listOf("f unread", "closed C 1", "closed C 1"), rows(content(favorites = listOf("f"), unread = listOf("f")), closed = listOf(tab, tab)))
        assertEquals("of the first five", listOf("a", "b", "closed C 1"), rows(content(recent = listOf("p", "a", "b", "c", "www.p", "d")), page = kept("p").url, closed = listOf(tab)))
    }

    @Test fun inPrivateOnlyWhatWasSavedOnPurpose() {
        val content = content(recent = listOf("a"), unread = listOf("u"))
        assertEquals(listOf("u unread"), rows(content, isPrivate = true, closed = listOf(tab)))
        assertEquals(listOf("private hint"), rows(content(recent = listOf("a")), isPrivate = true))
        assertEquals(emptyList<String>(), rows(content(favorites = listOf("f")), isPrivate = true))
    }

    @Test fun aSentenceStandsThereOnlyWhileNothingIsKept() {
        assertEquals(listOf("hint"), rows(content()))
        assertEquals(emptyList<String>(), rows(content(favorites = listOf("f"))))
        assertEquals(listOf("closed C 1"), rows(content(), closed = listOf(tab)))
        assertEquals("the page on the screen alone is kept", emptyList<String>(), rows(content(unread = listOf("p")), page = kept("p").url))
    }

    @Test fun theLastTwoClosesAreOfferedNewestFirst() {
        val store = TabStore()
        val tabs = listOf("a", "b", "c").map { store.open(url = "https://$it.example/", title = it) }
        val _ = store.open(url = "https://front.example/")
        for (tab in tabs) store.close(tab)
        assertEquals(listOf("closed c 1", "closed b 1"), store.closedRows(me).map { it.said() })
        assertEquals("another profile's", emptyList<SearchRow>(), store.closedRows(UUID.randomUUID()))
        val hidden = store.open(url = "https://p.example/", isPrivate = true)
        store.close(hidden)
        assertNull(store.closedRows(me).find { it.url == "https://p.example/" })
    }
}
