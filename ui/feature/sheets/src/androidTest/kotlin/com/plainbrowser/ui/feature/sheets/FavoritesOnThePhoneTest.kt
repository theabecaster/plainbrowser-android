package com.plainbrowser.ui.feature.sheets

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.Favorite
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.compose.ReorderRules
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FavoritesOnThePhoneTest : ScreenOnThePhone("favorites", rows = "favoriteRow") {
    private class Store(count: Int = 5) : FavoritesStore {
        @Volatile var stored = (listOf("Wikipedia" to "en.wikipedia.org", "Birds" to "birds.example", "Heron" to "heron.example", "Reeds" to "reeds.example", "Tides" to "tides.example") + (6..40).map { "Page $it" to "page$it.example" })
            .take(count).mapIndexed { at, (name, host) -> Favorite("https://$host/", name, at, 10L + at) }
        @Volatile var fails = false

        override suspend fun favorites() = if (fails) throw IOException() else stored
        override suspend fun rename(id: Long, title: String) = changes { it.map { one -> if (one.id == id) one.copy(title = title) else one } }
        override suspend fun remove(id: Long) = changes { it.filter { one -> one.id != id } }
        override suspend fun move(id: Long, after: List<Long>) = changes { ReorderRules.behind(it, id, after, Favorite::id) }
        private val told = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override fun changes() = told
        /** Another app changes the list. */
        fun elsewhere(work: (List<Favorite>) -> List<Favorite>) {
            stored = work(stored)
            assertTrue(told.tryEmit(Unit))
        }
        private fun changes(work: (List<Favorite>) -> List<Favorite>) { if (fails) throw IOException() else stored = work(stored) }
        fun names() = stored.map { it.title }
    }

    private fun inSheet(store: Store = Store(), isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) =
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> favoritesSheet(place, "favorites", menu, FavoritesModel(store, scope), actions, of = null) }) {
            if (!store.fails) store.stored.firstOrNull()?.title?.let { first -> val _ = row(first) }
            test(it)
        }

    private fun AccessibilityNodeInfo.place() = Rect().also(::getBoundsInScreen)
    private fun shown() = byId("favoriteRow").sortedBy { it.place().top }.map { row -> row.all().firstNotNullOf { it.text }.toString() }
    private fun acts(title: String, name: String) {
        val row = generateSequence(row(title)) { it.parent }.first { node -> node.actionList.any { "${it.label}" == name } }
        assertTrue(row.performAction(row.actionList.first { "${it.label}" == name }.id))
    }
    private fun canDo(title: String) = generateSequence(row(title)) { it.parent }.flatMap { it.actionList.asSequence() }.mapNotNull { it.label?.toString() }.toSet()
    /** The handle's middle is a finger's width from the row's end. */
    private fun dragsHandle(title: String, by: Float, ends: Int = MotionEvent.ACTION_UP, second: Pair<Float, Float>? = null, holds: () -> Unit = {}) {
        val place = row(title).place()
        val x = place.right - 32 * instrumentation.targetContext.resources.displayMetrics.density
        goes(x, place.exactCenterY(), x, place.exactCenterY() + by, ends, second, holds = holds)
    }
    private fun field() = waitFor("the field") { byId("android:id/edit").firstOrNull() }
    private fun type(text: String) = check(field().performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    ))

    @Test fun aTapOpensThePageAndDoneCloses() = inSheet { _ ->
        assertTrue(row("Birds").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        press("Done")
        assertEquals(listOf("open https://birds.example/", "done"), onMain { asked.toList() })
    }

    /** Edit has its own Done, which leaves the sheet where it is; a tap renames meanwhile. */
    @Test fun editingRenamesAndItsDoneEndsOnlyThat() {
        val store = Store()
        inSheet(store) { activity ->
            val height = row("Birds").place().height()
            press("Edit")
            hasNot("Edit")
            frames()
            assertEquals("a row keeps its height", height, row("Birds").place().height())
            picture(activity, "editing")
            assertTrue(row("Birds").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            has("Rename Favorite")
            type("Coast")
            frames()
            picture(activity, "rename")
            press("Rename")
            val _ = row("Coast")
            press("Done")
            has("Edit")
            assertEquals("no page and no end", emptyList<String>(), onMain { asked.toList() })
            until("stored") { store.names()[1] == "Coast" }
        }
    }

    @Test fun doneOnTheKeyboardSavesTheName() {
        val store = Store()
        inSheet(store) { _ ->
            acts("Birds", "Rename")
            type("Coast")
            assertTrue(field().performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
            hasNot("Rename Favorite")
            val _ = row("Coast")
            until("stored") { store.names()[1] == "Coast" }
        }
    }

    @Test fun aRenameThatIsCancelledChangesNothing() {
        for (isBack in listOf(false, true)) inSheet { _ ->
            acts("Birds", "Rename")
            type("Coast")
            if (!isBack) press("Cancel")
            // The first Back may be the keyboard's.
            else until("Back is Cancel") {
                if (words("Rename Favorite").isNotEmpty()) assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                frames()
                words("Rename Favorite").isEmpty()
            }
            hasNot("Rename Favorite")
            val _ = row("Birds")
        }
    }

    @Test fun aFingerMovesARowByItsHandle() {
        val store = Store()
        inSheet(store) { activity ->
            press("Edit")
            frames()
            val height = row("Birds").place().height()
            dragsHandle("Wikipedia", height * 2.1f) { picture(activity, "held") }
            until("its new place") { store.names() == listOf("Birds", "Heron", "Wikipedia", "Reeds", "Tides") }
            frames()
            assertEquals(store.names(), shown())
            dragsHandle("Tides", height * -4f)
            until("the first place") { store.names() == listOf("Tides", "Birds", "Heron", "Wikipedia", "Reeds") }
            frames()
            assertEquals(store.names(), shown())
        }
    }

    /** A second finger takes another row by its handle and lets go: it moves nothing, and the first one's move counts. */
    @Test fun aSecondFingerMovesNothing() {
        val store = Store()
        inSheet(store) { _ ->
            press("Edit")
            frames()
            val height = row("Birds").place().height()
            val second = row("Tides").place().exactCenterY()
            dragsHandle("Wikipedia", height * 1.1f, second = second to -height * 2.1f)
            until("the first finger's move") { store.names() == listOf("Birds", "Wikipedia", "Heron", "Reeds", "Tides") }
            frames()
            assertEquals(store.names(), shown())
            dragsHandle("Tides", height * -4f)
            until("and the next drag goes") { store.names().first() == "Tides" }
        }
    }

    /** Another app saves a page and deletes one while the row is held: it stays in the finger, and lands below the row that it was seen under. */
    @Test fun aListThatChangesUnderAHeldRowKeepsItsPlace() {
        val store = Store()
        inSheet(store) { _ ->
            press("Edit")
            frames()
            dragsHandle("Wikipedia", row("Birds").place().height() * 2.1f) {
                assertEquals(listOf("Birds", "Heron", "Wikipedia"), shown().take(3))
                store.elsewhere { all -> listOf(Favorite("https://egret.example/", "Egret", 0, 90)) + all.filter { it.title != "Birds" } }
                val _ = row("Egret")
                hasNot("Birds")
            }
            until("its place") { store.names() == listOf("Egret", "Heron", "Wikipedia", "Reeds", "Tides") }
            frames()
            assertEquals(store.names(), shown())
        }
    }

    /** No finger let go of it: the rows stand as before, and nothing is saved. */
    @Test fun aMoveThatAndroidTakesAwayMovesNothing() {
        val store = Store()
        inSheet(store) { _ ->
            press("Edit")
            frames()
            val before = shown()
            dragsHandle("Wikipedia", row("Birds").place().height() * 2.1f, ends = MotionEvent.ACTION_CANCEL)
            frames()
            assertEquals(before, shown())
            assertEquals(before, store.names())
        }
    }

    /** Held over the list's end it goes on, further than the screen, to the last page, which every screen shows at the end. */
    @Test fun aLongListScrollsUnderAHeldRow() {
        val store = Store(count = 40)
        inSheet(store) { _ ->
            press("Edit")
            frames()
            val place = byId("favorites.list").first().place()
            dragsHandle("Birds", place.bottom - row("Birds").place().exactCenterY() - 4) { val _ = row("Page 40") }
            until("a place far below") { store.names().indexOf("Birds") > 20 }
        }
    }

    @Test fun talkBackMovesARow() {
        val store = Store()
        inSheet(store) { _ ->
            assertEquals("not before Edit", emptySet<String>(), canDo("Birds") intersect setOf("Move Up", "Move Down"))
            press("Edit")
            until("the actions") { "Move Down" in canDo("Wikipedia") }
            assertTrue("the first goes nowhere up", "Move Up" !in canDo("Wikipedia"))
            assertTrue("the last nowhere down", "Move Down" !in canDo("Tides"))
            acts("Wikipedia", "Move Down")
            until("stored") { store.names().take(2) == listOf("Birds", "Wikipedia") }
        }
    }

    /** The minus shows the button, and only that deletes. */
    @Test fun theMinusAsksByTheButtonBehindTheRow() {
        val store = Store()
        inSheet(store) { activity ->
            press("Edit")
            frames()
            val place = row("Heron").place()
            val density = instrumentation.targetContext.resources.displayMetrics.density
            tapOn((place.left + 31 * density).toInt(), place.centerY())
            frames()
            picture(activity, "minus")
            assertEquals(5, store.names().size)
            tapOn((place.right - 30 * density).toInt(), place.centerY())
            until("deleted") { "Heron" !in store.names() }
        }
    }

    @Test fun aSwipeToTheRightRenames() = inSheet { activity ->
        val density = activity.resources.displayMetrics.density
        val place = Rect().also(row("Birds")::getBoundsInScreen)
        drags(row("Birds"), 0.25f)
        frames()
        picture(activity, "swiped-right")
        val blue = span(place, place.top + (24 * density).toInt(), 0x2366F0)
        assertEquals("to the card's side", 10f, blue.first / density, 1f)
        assertEquals("its width", 60f, blue.count() / density, 1f)
        assertTrue("its name", pixels(Rect(place.left, place.top + (46 * density).toInt(), place.left + blue.last, place.bottom), 0x2366F0).single() == 0)
        drags(row("Heron"), 0.75f)
        has("Rename Favorite")
        frames()
        val field = Rect().also(field()::getBoundsInScreen)
        val glass = shot(Rect(field.right - field.height(), field.centerY(), field.right - field.height() + 1, field.centerY() + 1)).single()
        assertTrue("the button's blue stays in the question: ${Integer.toHexString(glass)}", Color.blue(glass) <= Color.red(glass))
    }

    /** [what] at 200 percent, as often as wide as at 100: its words, and not the rule that they go by. */
    private fun grows(what: String, by: Float, width: () -> Int) {
        val (usual, largest) = listOf(1f, 2f).map { scale -> var wide = 0; inSheet(fontScale = scale) { wide = width() }; wide }
        assertEquals("$what: $usual and $largest px", by, largest.toFloat() / usual, 0.03f)
    }

    /** Against the same word in the same face: 29 dp, its size without an end, is too near for a ratio of two sizes, each with its own rounding. */
    @Test fun theTitleEndsAtItsSize() {
        // On a narrow screen the buttons make a large title smaller (`WholeOrLess`).
        windowWidth = 420
        val isRead = CountDownLatch(1)
        onMain { Serif.load(instrumentation.targetContext) { isRead.countDown() } }
        assertTrue("the font", isRead.await(10, TimeUnit.SECONDS))
        for ((scale, size) in listOf(1f to 17f, 2f to 28f)) inSheet(fontScale = scale) { activity ->
            val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = onMain { Serif.face(size) }; textSize = size * activity.resources.displayMetrics.density }.measureText("Favorites")
            // Android's scales go in hundredths, so the size ends up to 0.2 dp under 28; one dp of it is 4 dp of this word.
            assertEquals("text $scale", word, waitFor("Favorites") { words("Favorites").firstOrNull() }.place().width().toFloat(), 1.25f * activity.resources.displayMetrics.density)
        }
    }

    @Test fun aSwipedRowsWordEndsAtItsSize() = grows("Delete", 16.5f / 13) {
        drags(row("Birds"), -0.25f)
        frames()
        inkWidth(waitFor("Delete") { words("Delete").firstOrNull() }.presses().place()) { red, green, blue -> minOf(red, green, blue) > 250 }
    }

    /** For TalkBack, Switch Access and Voice Access: nothing lies over the row, and its button has its name. */
    @Test fun anOpenRowAndItsButtonAreInReach() = inSheet { _ ->
        drags(row("Birds"), -0.25f)
        frames()
        assertEquals(5, byId("favoriteRow").size)
        press("Delete")
        until("deleted") { byId("favoriteRow").size == 4 }
        hasNot("Birds")
        drags(row("Heron"), 0.25f)
        frames()
        val _ = row("Heron")
        press("Rename")
        has("Rename Favorite")
    }

    /** All in one turn of the main thread, so no button was laid out before the lift: the row stands where it stands after a slow finger. */
    @Test fun aQuickSwipeEndsAtTheButtonThatItGoesTo() = inSheet(fontScale = 2f) { activity ->
        val shut = row("Birds").place()
        fun now() = listOf("Delete", "Rename").map { name -> words(name).firstOrNull()?.presses()?.place() }
        fun flicks(vararg by: Float) {
            onMain {
                val down = SystemClock.uptimeMillis()
                var time = down
                fun touch(action: Int, part: Float) = MotionEvent.obtain(down, time, action, shut.exactCenterX() + shut.width() * part, shut.exactCenterY(), 0).run {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                    val _ = activity.window.decorView.dispatchTouchEvent(this)
                    recycle()
                }
                touch(MotionEvent.ACTION_DOWN, 0f)
                for (at in by) {
                    time += 8
                    touch(MotionEvent.ACTION_MOVE, at)
                }
                time += 8
                touch(MotionEvent.ACTION_UP, by.last())
            }
            frames()
        }
        fun closes() {
            flicks(0f)
            until("shut") { now().all { it == null } }
        }
        drags(row("Birds"), -0.4f)
        frames()
        val atDelete = now()
        closes()
        drags(row("Birds"), 0.4f)
        frames()
        val atRename = now()
        assertEquals("one button each: $atDelete $atRename", listOf(true, false, false, true), (atDelete + atRename).map { it != null })
        assertTrue("each by its own width: $atDelete $atRename", atDelete[0]!!.width() != atRename[1]!!.width())
        flicks(-0.3f, -0.6f, -0.8f)
        assertEquals("over from the other button", atDelete, now())
        closes()
        flicks(0.1f, 0.25f, 0.4f)
        assertEquals("before any was laid out", atRename, now())
    }

    @Test fun theMenuOfARowDeletes() = inSheet { activity ->
        holds("Heron", "Open", "Rename", "Copy Link", "Delete")
        picture(activity, "row-menu")
        press("Delete")
        hasNot("Heron")
    }

    @Test fun aChangeThatFailsSaysSoAndTheRowIsBack() {
        val store = Store()
        inSheet(store) { activity ->
            store.fails = true
            acts("Heron", "Delete")
            has("Plain couldn't change your favorites. Try again.")
            frames()
            picture(activity, "could-not")
            store.fails = false
            press("OK")
            hasNot("Plain couldn't change your favorites. Try again.")
        }
    }

    @Test fun aListThatCannotBeReadOffersAnotherTry() {
        val store = Store().apply { fails = true }
        inSheet(store) { _ ->
            has("Plain couldn't load your favorites.")
            store.fails = false
            press("Try Again")
            val _ = row("Birds")
        }
    }

    // --- Pictures ---

    @Test fun day() = inSheet { picture(it, "day") }
    @Test fun nightEditing() = inSheet(isDark = true) { activity ->
        press("Edit")
        frames()
        picture(activity, "night-editing")
    }
    @Test fun coal() = inSheet(isPrivate = true) { picture(it, "private") }
    @Test fun nightRename() = inSheet(isDark = true) { activity -> asksForAName(activity, "night-rename") }
    @Test fun coalRename() = inSheet(isPrivate = true) { activity -> asksForAName(activity, "private-rename") }
    @Test fun spanishRename() = inSheet(language = "es-ES") { activity -> asksForAName(activity, "spanish-rename", "Renombrar", "Renombrar favorito") }
    private fun asksForAName(activity: ComponentActivity, picture: String, rename: String = "Rename", title: String = "Rename Favorite") {
        acts("Birds", rename)
        has(title)
        val _ = field()
        frames()
        picture(activity, picture)
    }
    @Test fun largeRename() = inSheet(fontScale = 2f) { activity ->
        drags(row("Birds"), 0.75f)
        has("Rename Favorite")
        frames()
        picture(activity, "large-rename")
    }
    @Test fun spanishLargeEditing() = inSheet(language = "es-ES", fontScale = 2f) { activity ->
        press("Editar")
        frames()
        picture(activity, "spanish-large-editing")
    }
    @Test fun empty() = inSheet(Store(count = 0)) { activity ->
        has("Tap More on a page, then Favorite.")
        picture(activity, "empty")
    }
}
