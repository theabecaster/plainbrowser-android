package com.plainbrowser.core.browsercore

import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class WindowMemoryTests {
    private val store = TabStore()
    private val window = store.windows[0].id
    private val memory = WindowMemory().apply { follow(store) }
    private val word = FieldText("heron", 1, 3)
    private val sheet = OpenSheet("more", "Large")

    private fun write(isPrivate: Boolean) = memory.values(window, isPrivate).apply {
        address = word
        sheet = this@WindowMemoryTests.sheet
        keep("more", mapOf("key" to listOf("heron")))
    }

    // What Android gets

    @Test fun aRegularWindowSavesItsFieldAndItsSheet() {
        write(isPrivate = false)
        assertEquals(SavedWindow(window, false, word, sheet), SavedWindow.of(window, false, memory))
    }

    /** A feature's sheet comes back by its name: nothing of what stood in it goes to Android. */
    @Test fun ofAFeaturesSheetTheNameAloneIsSaved() {
        memory.values(window, isPrivate = false).run {
            sheet = OpenSheet("history")
            keep("history", mapOf("key" to listOf("heron")))
        }
        assertEquals(SavedWindow(window, false, sheet = OpenSheet("history", "")), SavedWindow.of(window, false, memory))
    }

    /** Also what the window's regular side holds stays out: Android's copy says "private" and nothing else. */
    @Test fun aPrivateWindowSavesItsIdAndTheWordAlone() {
        write(isPrivate = true)
        write(isPrivate = false)
        assertEquals(SavedWindow(window, true, null, null), SavedWindow.of(window, true, memory))
    }

    @Test fun aModeNobodyKnowsIsSavedAsPrivate() {
        write(isPrivate = false)
        assertEquals(SavedWindow(window, true, null, null), SavedWindow.of(window, null, memory))
    }

    @Test fun aRegularWindowSavesNothingPrivate() {
        write(isPrivate = true)
        assertEquals(SavedWindow(window, false, null, null), SavedWindow.of(window, false, memory))
    }

    @Test fun onlyATextThatFitsIsSaved() {
        val most = FixedChoices.savedTextLimit
        for ((length, isSaved) in listOf(0 to false, 1 to true, most to true, most + 1 to false)) {
            memory.values(window, isPrivate = false).address = FieldText("a".repeat(length))
            assertEquals(isSaved, SavedWindow.of(window, false, memory).address != null, "$length")
        }
    }

    // After the process

    @Test fun aNewProcessTakesWhatWasSaved() {
        memory.restore(SavedWindow(window, false, word, sheet))
        assertEquals(word to sheet, memory.values(window, false).run { address to this.sheet })
        assertNull(memory.values(window, true).address)
    }

    /** An Activity made anew in the living process: the bundle may lack a long text, and never has what Compose remembers. */
    @Test fun whatTheProcessKnowsIsNewerThanWhatWasSaved() {
        val known = write(isPrivate = false)
        memory.restore(SavedWindow(window, false, FieldText("old"), null))
        assertSame(known, memory.values(window, false))
        assertEquals(word, known.address)
    }

    @Test fun nothingComesBackForAPrivateWindow() {
        memory.restore(SavedWindow(window, true, word, sheet))
        for (isPrivate in listOf(false, true)) assertNull(memory.values(window, isPrivate).address)
    }

    // What goes

    @Test fun theModesAreApart() {
        write(isPrivate = true)
        assertNull(memory.values(window, false).address)
        assertNull(memory.values(window, false).composed("more"))
    }

    @Test fun aWindowThatClosesTakesBothAlong() {
        val other = store.addWindow()
        val gone = listOf(write(isPrivate = false), write(isPrivate = true))
        memory.values(other, false).address = word
        store.open(window = window)
        store.closeWindow(window)
        for ((held, isPrivate) in gone.zip(listOf(false, true))) assertNotSame(held, memory.values(window, isPrivate))
        assertEquals(word, memory.values(other, false).address)
    }

    @Test fun theLastPrivateTabTakesWhatIsPrivateAlong() {
        val regular = write(isPrivate = false)
        val first = store.open(window = window, isPrivate = true)
        val second = store.open(window = window, isPrivate = true)
        val held = write(isPrivate = true)
        store.close(first)
        assertSame(held, memory.values(window, true))
        store.close(second)
        assertNotSame(held, memory.values(window, true))
        assertSame(regular, memory.values(window, false))
    }

    /** An old screen writes what it shows once more as it goes, and something may hold it for long. */
    @Test fun whatWentHoldsNothingPrivateAndTakesNothingMore() {
        for (closes in listOf<(UUID) -> Unit>({ store.close(it) }, { store.closeWindow(window) })) {
            if (store.window(window) == null) store.addWindow(window)
            val tab = store.open(window = window, isPrivate = true)
            val held = write(isPrivate = true)
            assertEquals(word to sheet, held.address to held.sheet)
            closes(tab)
            fun left() = listOf(held.address, held.sheet, held.composed("more"))
            assertEquals(listOf(null, null, null), left())
            held.address = word
            held.sheet = sheet
            held.keep("more", mapOf("key" to listOf("heron")))
            assertEquals(listOf(null, null, null), left())
            assertNull(memory.values(window, isPrivate = true).address)
        }
    }

    /** An Activity that Android makes anew asks for them again, and an ordinary window's are its own to the end. */
    @Test fun whatStaysIsNotEmptied() {
        val first = store.open(window = window, isPrivate = true)
        val regular = write(isPrivate = false)
        write(isPrivate = true)
        assertEquals(word, memory.values(window, isPrivate = true).address)
        store.close(first)
        assertEquals(word, regular.address)
        regular.address = null
        assertNull(memory.values(window, isPrivate = false).address)
    }

    /** Both modes stand in the same window. */
    @Test fun aWindowsFoldsStayUntilItCloses() {
        val folds = listOf(LayoutFold(LayoutRect(400.0, 0.0, 0.0, 700.0), isSeparating = true))
        val other = store.addWindow()
        assertEquals(emptyList<LayoutFold>(), memory.folds(window))
        memory.keep(window, folds)
        memory.keep(other, folds)
        store.close(store.open(window = window, isPrivate = true))
        assertEquals(folds, memory.folds(window))
        store.open(window = window)
        store.closeWindow(window)
        assertEquals(emptyList<LayoutFold>(), memory.folds(window))
        assertEquals(folds, memory.folds(other))
    }

    /** The stored session brings a store of its own (`AppTabs`): the one before it is over. */
    @Test fun itFollowsOneStore() {
        val next = TabStore()
        next.addWindow(window)
        memory.follow(next)
        val held = write(isPrivate = true)
        store.close(store.open(window = window, isPrivate = true))
        assertSame(held, memory.values(window, true))
        next.close(next.open(window = window, isPrivate = true))
        assertNotSame(held, memory.values(window, true))
    }

    @Test fun whatComposeRemembersIsKeptByHost() {
        val values = write(isPrivate = false)
        values.keep("other", mapOf("key" to listOf(2)))
        values.forget("more")
        assertNull(values.composed("more"))
        assertEquals(mapOf("key" to listOf(2)), values.composed("other"))
    }

    @Test fun theTabInFrontSaysTheMode() {
        val id = UUID.randomUUID()
        store.addWindow(id)
        fun shown() = store.window(id)!!.showsPrivate
        assertNull(shown())
        val regular = store.open(window = id)
        assertEquals(false, shown())
        store.open(window = id, isPrivate = true)
        assertEquals(true, shown())
        store.select(regular)
        assertEquals(false, shown())
    }
}
