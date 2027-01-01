package com.plainbrowser.ui.feature.sheets

import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.HistoryVisit
import java.io.IOException
import java.time.ZoneId
import java.util.TimeZone
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryOnThePhoneTest : ScreenOnThePhone("history", rows = "historyRow") {
    private val now = Instant.parse("2026-12-10T20:00:00Z")
    private val some = listOf(
        Triple("https://www.example.com/birds", "Birds of the coast", 1), Triple("https://example.org/", "Example", 14), Triple("https://news.example.com/world/a-long-address-of-a-page", "A page whose title is far too long for one line of a phone", 40),
        Triple("https://example.com/quiet", "", 24 * 60), Triple("https://example.net/recipes/bread", "Bread", 25 * 60), Triple("https://example.com/old", "Last year's page", 400 * 24 * 60),
    ).mapIndexed { at, (url, title, ago) -> HistoryVisit(url, title, now - ago.minutes, id = 100L - at) }

    private class Store(@Volatile var visits: List<HistoryVisit>) : HistoryStore {
        @Volatile var fails = false
        @Volatile var deletes = 0
        override fun changes() = emptyFlow<Unit>()
        override suspend fun visits(text: String, limit: Int) = if (fails) throw IOException() else visits.filter { text in it.url }.take(limit)
        override suspend fun delete(url: String) {
            deletes++
            if (fails) throw IOException() else visits = visits.filter { it.url != url }
        }
        override suspend fun clear(start: Instant?) { if (fails) throw IOException() else visits = if (start == null) emptyList() else visits.filter { it.visitedAt < start } }
    }

    private fun inSheet(store: Store = Store(some), isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) =
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> historySheet(place, "history", menu, HistoryModel(store, scope, { now }, { ZoneId.of("America/New_York") }), actions, of = null) }, test)

    private fun type(text: String) = check(waitFor("the field") { byId("history.search").firstOrNull() }.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    ))

    /** The times go by the zone of the days, whatever the phone's own is. */
    @Test fun visitsStandUnderTheirDays() {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        try { inSheet { _ -> daysAndTimes() } } finally { TimeZone.setDefault(before) }
    }

    private fun daysAndTimes() {
        val said = said()
        for (text in listOf("Today", "Birds of the coast", "example.com/birds", "2:59 PM", "Yesterday", "example.com/quiet", "Clear…", "Done")) assertTrue("$text in $said", said.any { it.replace('\u202F', ' ') == text })
        assertTrue("$said", said.any { "2025" in it })
    }

    /** Points on an iPhone 17: a row 68, the first one 194 under the sheet's edge, 64 from a card to the next one. */
    @Test fun theListHasTheIPhonesAir() = inSheet { activity ->
        fun place(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        // Each part is a whole number of pixels: over the first card stand eight of them.
        fun assertDp(what: String, expected: Float, pixels: Int, parts: Int = 2) = assertEquals(what, expected, pixels / activity.resources.displayMetrics.density, parts * 0.5f / activity.resources.displayMetrics.density + 0.3f)
        val first = place(row("Birds of the coast"))
        assertDp("a row", 68f, place(row("Example")).height())
        assertDp("the first card", 194f, first.top - place(byId("history").first()).top, parts = 8)
        assertDp("the next card", 64f, place(row("example.com/quiet")).top - place(row("A page whose title is far too long for one line of a phone")).bottom)
    }

    /** The second line and the time in ink at half strength, and no handle on a sheet that is only ever whole. */
    @Test fun aRowIsQuietAndTheSheetHasNoHandle() = inSheet { activity ->
        val row = Rect().also(row("Example")::getBoundsInScreen)
        val (half, second) = pixels(row, 0x848D90, 0x4E5D67)
        assertTrue("$half of half the ink, $second of the darker one", half > 50 && second < half / 10)
        val top = Rect().also(byId("history").first()::getBoundsInScreen).top
        val density = activity.resources.displayMetrics.density
        val middle = activity.resources.displayMetrics.widthPixels / 2
        val dark = pixels(Rect(middle - 10, top, middle + 10, top + (11 * density).toInt()), 0x989D9A, 0x999E9B, 0x979C99).sum()
        assertEquals("a handle", 0, dark)
    }

    @Test fun aTapOpensThePageAndDoneCloses() = inSheet { _ ->
        assertTrue(row("Birds of the coast").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        press("Done")
        assertEquals(listOf("open https://www.example.com/birds", "done"), onMain { asked.toList() })
    }

    @Test fun aSearchNarrowsTheListAndSaysWhenNothingMatches() = inSheet { _ ->
        type("org")
        hasNot("Birds of the coast")
        has("Example")
        type("dinosaurs")
        has("No Results for “dinosaurs”")
        has("Check the spelling or try a new search.")
        press("Clear")
        has("Birds of the coast")
    }

    @Test fun theMenuOfARowCopiesAndDeletes() = inSheet { _ ->
        assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        has("Open")
        press("Copy Link")
        until("the copy") { onMain { asked.toList() } == listOf("copy https://example.org/") }
        assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        press("Delete")
        hasNot("Example")
        has("Birds of the coast")
    }

    /** What a swipe does, for whoever cannot swipe. */
    @Test fun talkBackDeletesARowWithoutASwipe() = inSheet { _ ->
        val row = generateSequence(row("Example")) { it.parent }.first { node -> node.actionList.any { "${it.label}" == "Delete" } }
        assertTrue(row.performAction(row.actionList.first { "${it.label}" == "Delete" }.id))
        hasNot("Example")
    }

    @Test fun aSwipeShowsDeleteAndATapBesideItClosesIt() = inSheet { activity ->
        val row = row("Example")
        val place = Rect().also(row::getBoundsInScreen)
        drags(row, -0.25f)
        frames()
        picture(activity, "swiped")
        has("Delete")
        tapOn(place.left + place.width() / 4, place.centerY())
        hasNot("Delete")
        assertEquals("it opened no page", emptyList<String>(), onMain { asked.toList() })
        assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertEquals(listOf("open https://example.org/"), onMain { asked.toList() })
    }

    /** A hold on a swiped row closes it and no more; the next one opens its menu. */
    @Test fun aHoldOnASwipedRowOnlyClosesIt() = inSheet { _ ->
        val place = Rect().also(row("Example")::getBoundsInScreen)
        val x = place.left + place.width() / 4f
        fun holds() = goes(x, place.exactCenterY(), x, place.exactCenterY(), holds = { Thread.sleep(1000) })
        drags(row("Example"), -0.25f)
        frames()
        holds()
        frames()
        assertTrue("no menu", words("Copy Link").isEmpty())
        holds()
        has("Copy Link")
    }

    private fun opened(title: String): Rect {
        val place = Rect().also(row(title)::getBoundsInScreen)
        drags(row(title), -0.25f)
        frames()
        return place
    }

    /** Points on an iPhone 17: the red box has 10 on both sides and 4 over it, and its word 12.5. */
    @Test fun theButtonBehindARowLiesOnThePaper() = inSheet { activity ->
        val density = activity.resources.displayMetrics.density
        val row = opened("Birds of the coast")
        val red = span(row, row.top + (22 * density).toInt(), RED)
        assertEquals("to the card's side", 10f, (row.width() - 1 - red.last) / density, 1f)
        assertTrue("$red", red.count() / density in 50f..75f)
        assertEquals("over it", 0, pixels(Rect(row.left, row.top, row.right, row.top + (3 * density).toInt()), RED).single())
        val card = span(row, row.centerY(), CARD)
        assertEquals("from the row", 10f, (red.first - 1 - card.last) / density, 1f)
    }

    /** The card's corners stay where they are: the row's own side is straight, in the first row too. */
    @Test fun anOpenRowIsStraightBesideItsButton() = inSheet { _ ->
        val row = opened("Birds of the coast")
        assertEquals(span(row, row.centerY(), CARD).last.toFloat(), span(row, row.top + 1, CARD).last.toFloat(), 1f)
    }

    @Test fun noLineStandsBesideAnOpenRow() = inSheet { activity ->
        fun lines(row: Rect) = listOf(row.top, row.bottom).map { y -> pixels(Rect(row.left + row.width() / 4, y - (2 * activity.resources.displayMetrics.density).toInt(), row.centerX(), y), CARD).single() }
        val row = Rect().also(row("Example")::getBoundsInScreen)
        val before = lines(row)
        val _ = opened("Example")
        val whole = (row.centerX() - row.left - row.width() / 4) * (2 * activity.resources.displayMetrics.density).toInt()
        assertTrue("lines: $before of $whole", before.all { it < whole })
        assertEquals(listOf(whole, whole), lines(row))
    }

    @Test fun theButtonBehindARowDeletesIt() = inSheet { _ ->
        val row = row("Example")
        val place = Rect().also(row::getBoundsInScreen)
        drags(row, -0.25f)
        frames()
        tapOn(place.right - place.width() / 20, place.centerY())
        hasNot("Example")
    }

    /** Past the line, but no finger lifted there: the row goes back. A finger that rests there and lifts deletes (`aLongSwipeDeletesAtOnceAndTheOtherWayDoesNothing`). */
    @Test fun aSwipeThatAndroidTakesAwayDeletesNothing() {
        val store = Store(some)
        inSheet(store) { activity ->
            val place = Rect().also(row("Example")::getBoundsInScreen)
            pullsAcross(place, activity.resources.displayMetrics.density, ends = MotionEvent.ACTION_CANCEL)
            frames()
            assertEquals(0, store.deletes)
            // It is back in its place: a tap opens the page.
            tapOn(place.centerX(), place.centerY())
            until("the page") { onMain { asked.toList() } == listOf("open https://example.org/") }
        }
    }

    private val many = List(40) { HistoryVisit("https://example.com/$it", "Page $it", now - it.minutes, id = 100L - it) }

    /** The list scrolls while the row still moves, which closes it. */
    @Test fun aDeleteThatWasTappedOutlivesItsMotion() {
        val store = Store(many)
        inSheet(store) { _ ->
            val place = tapsDelete("Page 3")
            tapOn(place.right - place.width() / 20, place.centerY())
            goes(place.exactCenterX(), place.exactCenterY() + 3 * place.height(), place.exactCenterX(), place.exactCenterY())
            until("deleted") { store.deletes > 0 }
            hasNot("Page 3")
            assertEquals("once", 1, store.deletes)
            assertEquals(39, store.visits.size)
        }
    }

    /** The sheet closes in the same moment. */
    @Test fun aDeleteThatWasTappedOutlivesItsRow() {
        val store = Store(many)
        inSheet(store) { activity ->
            val _ = tapsDelete("Page 3")
            onMain { activity.setContentView(View(activity)) }
            until("deleted") { store.deletes > 0 }
            frames()
            assertEquals("once", 1, store.deletes)
        }
    }

    private fun tapsDelete(title: String): Rect {
        val row = row(title)
        val place = Rect().also(row::getBoundsInScreen)
        drags(row, -0.25f)
        frames()
        tapOn(place.right - place.width() / 20, place.centerY())
        return place
    }

    @Test fun aLongSwipeDeletesAtOnceAndTheOtherWayDoesNothing() {
        val store = Store(some)
        inSheet(store) { activity ->
            drags(row("Example"), 0.7f)
            frames()
            has("Example")
            val place = Rect().also(row("Example")::getBoundsInScreen)
            drags(row("Example"), -0.75f)
            frames()
            assertEquals("three quarters of the row", 0, store.deletes)
            tapOn(place.left + place.width() / 20, place.centerY())
            frames()
            pullsAcross(place, activity.resources.displayMetrics.density)
            until("deleted") { store.deletes == 1 }
            hasNot("Example")
            has("Birds of the coast")
        }
    }

    @Test fun clearAsksFirst() = inSheet { activity ->
        press("Clear…")
        press("Today")
        has("Clear today's history?")
        frames()
        picture(activity, "question")
        // It has no Cancel: a touch beside it is the way out.
        assertTrue("no Cancel in ${said()}", words("Cancel").isEmpty())
        activity.resources.displayMetrics.run { tapOn(widthPixels / 2, heightPixels * 3 / 4) }
        hasNot("Clear today's history?")
        assertEquals("the touch did nothing else", emptyList<String>(), onMain { asked.toList() })
        has("Birds of the coast")
        press("Clear…")
        press("Today")
        press("Clear Today")
        hasNot("Birds of the coast")
        has("example.com/quiet")
        press("Clear…")
        press("All History")
        press("Clear All History")
        has("Pages you visit show up here.")
        assertTrue("nothing to search or clear", words("Clear…").isEmpty() && byId("history.search").isEmpty())
    }

    @Test fun aDeleteThatFailsSaysSo() {
        val store = Store(some)
        inSheet(store) { _ ->
            store.fails = true
            assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            press("Delete")
            has("Plain couldn't change your history. Try again.")
            store.fails = false
            press("OK")
            hasNot("Plain couldn't change your history. Try again.")
        }
    }

    @Test fun aListThatCannotBeReadOffersAnotherTry() {
        val store = Store(some).apply { fails = true }
        inSheet(store) { activity ->
            has("Plain couldn't load your history.")
            frames()
            picture(activity, "failed")
            store.fails = false
            press("Try Again")
            has("Birds of the coast")
        }
    }

    // --- Pictures ---

    @Test fun day() = inSheet { picture(it, "day") }
    @Test fun night() = inSheet(isDark = true) { picture(it, "night") }
    @Test fun coal() = inSheet(isPrivate = true) { picture(it, "private") }
    @Test fun spanish() = inSheet(language = "es-ES") { activity ->
        assertTrue("${said()}", said().any { it == "Hoy" })
        frames()
        picture(activity, "spanish")
    }
    /** The field is no higher than its text, and the highest and the lowest letters still end inside it. */
    @Test fun theFieldCutsNoLetterAtTheLargestSize() = inSheet(fontScale = 2f) { activity ->
        type("Ángel, qué gÿpj")
        frames()
        val field = Rect().also(byId("history.search").first()::getBoundsInScreen)
        fun dark(place: Rect) = shot(place).count { it and 0xFF < 0xA0 }
        assertTrue("letters in $field", dark(field) > 100)
        assertEquals("cut above", 0, dark(Rect(field.left, field.top, field.right, field.top + 1)))
        assertEquals("cut below", 0, dark(Rect(field.left, field.bottom - 1, field.right, field.bottom)))
        picture(activity, "large-field")
    }
    @Test fun noHit() = inSheet { activity ->
        type("dinosaurs")
        has("No Results for “dinosaurs”")
        frames()
        picture(activity, "no-hit")
    }
    @Test fun noHitLargeInSpanish() = inSheet(isDark = true, language = "es-MX", fontScale = 2f) { activity ->
        type("dinosaurios")
        has("No hay resultados sobre “dinosaurios”")
        frames()
        picture(activity, "no-hit-large")
    }
    @Test fun largeText() = inSheet(fontScale = 2f) { picture(it, "large-text") }
    @Test fun largeQuestion() = inSheet(fontScale = 2f) { activity ->
        press("Clear…")
        press("Last Hour")
        has("Clear the last hour of history?")
        frames()
        picture(activity, "large-question")
    }
    @Test fun rowMenu() = inSheet { activity ->
        assertTrue(row("Example").performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        has("Copy Link")
        frames()
        picture(activity, "row-menu")
    }
    @Test fun empty() = inSheet(Store(emptyList())) { activity ->
        has("Pages you visit show up here.")
        frames()
        picture(activity, "empty")
    }

    private companion object {
        const val RED = 0xFF383C
        const val CARD = 0xFFF9EE
    }
}
