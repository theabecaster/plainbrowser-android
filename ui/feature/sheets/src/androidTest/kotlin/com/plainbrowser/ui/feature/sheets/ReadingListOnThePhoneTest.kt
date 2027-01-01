package com.plainbrowser.ui.feature.sheets

import android.graphics.Rect
import android.os.Bundle
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.ReadingListItem
import java.io.IOException
import java.util.Locale
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingListOnThePhoneTest : ScreenOnThePhone("readingList", rows = "readingListRow") {
    private val now = Instant.parse("2026-12-10T20:00:00Z")
    private fun item(id: Long, url: String, title: String?, isRead: Boolean = false, copyLength: Int? = null) =
        ReadingListItem(url, "", title, addedAt = now - id.hours, readAt = if (isRead) now - id.hours else null, copyLength = copyLength, id = id)
    private val some = listOf(
        item(1, "https://www.example.com/birds", "Birds of the coast", copyLength = 7_000), item(2, "https://example.org/", "Example"),
        item(3, "https://news.example.com/world", "A page whose title is so long that it takes a second line on a phone, and ends there", copyLength = 24_000),
        item(4, "https://example.net/bread", "Bread", isRead = true), item(5, "https://example.com/quiet", null, isRead = true),
    )

    private class Store(@Volatile var items: List<ReadingListItem>) : ReadingListStore {
        @Volatile var fails = false
        val told = MutableSharedFlow<Unit>()
        override suspend fun items(text: String, limit: Int) = if (fails) throw IOException() else items.filter { text in it.url }.sortedBy { it.isRead }
        override suspend fun opened(url: String, date: Instant) {
            val item = items.first { it.url == url }
            if (item.readAt == null) setRead(item.id!!, date)
        }
        override suspend fun setRead(id: Long, date: Instant?) { if (fails) throw IOException() else items = items.map { if (it.id == id) it.copy(readAt = date) else it } }
        override suspend fun remove(id: Long) { if (fails) throw IOException() else items = items.filter { it.id != id } }
        override fun changes() = told
    }

    private fun inSheet(store: Store = Store(some), isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) =
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> readingListSheet(place, "readingList", menu, ReadingListModel(store, scope) { now }, actions, of = null) }) {
            if (!store.fails) store.items.firstOrNull()?.title?.let { title -> val _ = row(title) }
            test(it)
        }

    private fun type(text: String) = check(waitFor("the field") { byId("readingList.search").firstOrNull() }.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    ))
    private fun state(title: String) = row(title).stateDescription?.toString()
    private fun acts(title: String, name: String) {
        val row = generateSequence(row(title)) { it.parent }.first { node -> node.actionList.any { "${it.label}" == name } }
        assertTrue(row.performAction(row.actionList.first { "${it.label}" == name }.id))
    }

    @Test fun unreadPagesStandAboveTheReadOnes() = inSheet { _ ->
        val said = said()
        val order = listOf("Birds of the coast", "example.com · 6 min", "Example", "example.org", "Read", "Bread", "example.com/quiet").map(said::indexOf)
        assertTrue("$order in $said", order.none { it < 0 } && order == order.sorted())
        assertEquals("Unread" to "Read", state("Example") to state("Bread"))
    }

    @Test fun aTapOpensThePageAndItIsRead() = inSheet { _ ->
        assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        until("read") { state("Example") == "Read" }
        press("Done")
        assertEquals(listOf("open https://example.org/", "done"), onMain { asked.toList() })
    }

    @Test fun aSwipeToTheRightMarksAndOneToTheLeftDeletes() {
        val store = Store(some)
        inSheet(store) { activity ->
            drags(row("Example"), 0.25f)
            frames()
            picture(activity, "swiped")
            drags(row("Birds of the coast"), 0.75f)
            until("read") { state("Birds of the coast") == "Read" }
            drags(row("Birds of the coast"), 0.75f)
            until("unread again") { state("Birds of the coast") == "Unread" }
            frames()
            val density = activity.resources.displayMetrics.density
            val place = Rect().also(row("Birds of the coast")::getBoundsInScreen)
            pullsAcross(place, density) {
                frames()
                picture(activity, "pulled-across")
                val front = place.left + span(place, place.centerY(), 0xFF383C).first
                val word = Rect(front, place.centerY() - (6 * density).toInt(), front + (40 * density).toInt(), place.centerY() + (6 * density).toInt())
                assertTrue("the word at the row's side", pixels(word, 0xFFFFFF).single() > 0)
            }
            // The row is out of sight before it is deleted, and one that is marked leaves its place, too.
            until("deleted, and not marked") { store.items.size == 4 }
            hasNot("Birds of the coast")
        }
    }

    /** The way back was quick, and the finger rested after it: past the line only its place counts. */
    @Test fun aFingerThatRestedPastTheLineMarks() = inSheet { _ ->
        dragsAndRests(row("Example"), 0.8f, 0.7f, still = 1_000)
        until("read") { state("Example") == "Read" }
    }

    /** The same way without the rest: it is on its way back. */
    @Test fun aFingerThatFliesBackMarksNothing() = inSheet { _ ->
        dragsAndRests(row("Example"), 0.8f, 0.7f, still = 0)
        frames()
        assertEquals("Unread", state("Example"))
    }

    /** Over the line, and back before the lift: by moves, or so quickly that only the lift itself is there. */
    @Test fun aFingerThatLiftsBeforeTheLineDeletesNothing() {
        for (isTold in listOf(true, false)) {
            val store = Store(some)
            inSheet(store) { activity ->
                pullsAcross(Rect().also(row("Example")::getBoundsInScreen), activity.resources.displayMetrics.density, lift = 0.6f, isTold = isTold)
                frames()
                assertEquals("told $isTold", some, store.items)
            }
        }
    }

    /** As when the window is made narrower under the finger: what was less than the line is more than that of the new width. */
    @Test fun aRowThatGetsNarrowerUnderTheFingerDeletesNothing() {
        val store = Store(some)
        inSheet(store) { activity ->
            val place = Rect().also(row("Example")::getBoundsInScreen)
            val from = place.right - 20 * activity.resources.displayMetrics.density
            goes(from, place.exactCenterY(), from - 0.8f * place.width(), place.exactCenterY()) {
                onMain { activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).run { setPadding(0, 0, width / 5, 0) } }
                frames()
                // Of its neighbour: a row that is still pulled is out of TalkBack's sight.
                val narrow = Rect().also(row("Birds of the coast")::getBoundsInScreen)
                assertTrue("$narrow in $place", narrow.width() < 0.82f * place.width())
            }
            frames()
            assertEquals(some, store.items)
        }
    }

    /** The button comes once the finger has pulled far enough, and then whole. A lift before that opens the row all the same. */
    @Test fun theButtonComesWhenTheRowIsFarEnough() = inSheet { activity ->
        val density = activity.resources.displayMetrics.density
        val place = Rect().also(row("Example")::getBoundsInScreen)
        fun red() = pixels(Rect(place.left, place.centerY(), place.right, place.centerY() + 1), 0xFF383C).single() / density
        fun pulls(by: Float, holds: () -> Unit) {
            val from = place.right - place.width() * 0.15f
            goes(from, place.exactCenterY(), from - by * density, place.exactCenterY()) { frames(); holds() }
            frames()
        }
        pulls(44f) { assertEquals("near its place", 0f, red(), 0f) }
        assertTrue("let go ${red()}", red() > 30f)
        tapOn(place.left + place.width() / 4, place.centerY())
        frames()
        pulls(180f) {
            picture(activity, "pulled-left")
            assertTrue("under the finger ${red()}", red() > 80f)
        }
    }

    /** Points on an iPhone: 50 and 80 at the most, however high the row is. */
    @Test fun theButtonsStopGrowingWithTheText() = inSheet(fontScale = 2f) { activity ->
        val density = activity.resources.displayMetrics.density
        fun high(place: Rect, x: Float, color: Int) = (place.left + (x * density).toInt()).let { pixels(Rect(it, place.top, it + 1, place.bottom), color).single() / density }
        val place = Rect().also(row("Example")::getBoundsInScreen)
        assertTrue("${place.height() / density}", place.height() / density > 90)
        drags(row("Example"), 0.3f)
        frames()
        picture(activity, "swiped-large")
        assertEquals("the capsule", 50f, high(place, 38f, 0x2366F0), 1f)
        tapOn(place.right - place.width() / 20, place.centerY())
        frames()
        drags(row("Example"), -0.3f)
        frames()
        picture(activity, "swiped-large-left")
        assertEquals("the box", 80f, high(place, place.width() / density - 28f, 0xFF383C), 1f)
    }

    @Test fun theMenuOfARowMarksCopiesAndDeletes() = inSheet { activity ->
        fun menu(title: String, mark: String) = holds(title, "Open", mark, "Copy Link", "Delete")
        menu("Example", "Mark as Read")
        picture(activity, "row-menu")
        press("Mark as Read")
        until("read") { state("Example") == "Read" }
        menu("Bread", "Mark as Unread")
        press("Mark as Unread")
        until("unread") { state("Bread") == "Unread" }
        menu("Bread", "Mark as Read")
        press("Copy Link")
        until("the copy") { onMain { asked.toList() } == listOf("copy https://example.net/bread") }
        menu("Bread", "Mark as Read")
        press("Delete")
        hasNot("Bread")
    }

    @Test fun talkBackDoesBothWithoutASwipe() = inSheet { _ ->
        acts("Example", "Mark Read")
        until("read") { state("Example") == "Read" }
        acts("Example", "Mark Unread")
        until("unread") { state("Example") == "Unread" }
        acts("Example", "Delete")
        hasNot("Example")
    }

    @Test fun aSearchNarrowsTheListAndSaysWhenNothingMatches() = inSheet { activity ->
        type("bread")
        hasNot("Birds of the coast")
        has("Bread")
        type("dinosaurs")
        has("No Results for “dinosaurs”")
        frames()
        picture(activity, "no-hit")
        press("Clear")
        has("Birds of the coast")
    }

    @Test fun aChangeThatFailsSaysSo() {
        val store = Store(some)
        inSheet(store) { _ ->
            store.fails = true
            acts("Example", "Delete")
            has("Plain couldn't change your reading list. Try again.")
            store.fails = false
            press("OK")
            hasNot("Plain couldn't change your reading list. Try again.")
        }
    }

    @Test fun aListThatCannotBeReadOffersAnotherTry() {
        val store = Store(some).apply { fails = true }
        inSheet(store) { activity ->
            has("Plain couldn't load your reading list.")
            picture(activity, "failed")
            store.fails = false
            press("Try Again")
            has("Birds of the coast")
        }
    }

    @Test fun theMinutesAreShortInEachLanguage() {
        assertEquals(listOf("6 min", "6 min"), listOf("en-US", "es-ES").map { readingTime(6, Locale.forLanguageTag(it)).replace('\u00A0', ' ') })
    }

    // --- Pictures ---

    @Test fun day() = inSheet { picture(it, "day") }
    @Test fun night() = inSheet(isDark = true) { picture(it, "night") }
    @Test fun coal() = inSheet(isPrivate = true) { picture(it, "private") }
    @Test fun spanish() = inSheet(language = "es-ES") { picture(it, "spanish") }
    @Test fun largeText() = inSheet(fontScale = 2f) { picture(it, "large-text") }
    @Test fun empty() = inSheet(Store(emptyList())) { activity ->
        has("Tap More on a page, then Read Later.")
        picture(activity, "empty")
    }
}
