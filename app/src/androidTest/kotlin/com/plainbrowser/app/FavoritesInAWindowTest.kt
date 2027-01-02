package com.plainbrowser.app

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.storage.addFavorite
import com.plainbrowser.core.storage.favorites
import com.plainbrowser.core.storage.removeFavorite
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The page on screen becomes a favorite by its chip, stands in the list, opens from there, and is one no more by the same chip. */
@RunWith(AndroidJUnit4::class)
class FavoritesInAWindowTest : PagesTest(hasFieldSheet = false) {
    private fun kept() = runBlocking { services.core().main.favorites().map { it.url } }
    /** The store is the test installation's, and other cases begin without favorites. */
    @After fun forget() = runBlocking { for (url in kept()) services.core().main.removeFavorite(url) }

    @Test fun theChipKeepsThePageAndTheListOpensIt() = HapticsOnThePhoneTest.Site("<!doctype html><title>heron</title><p>heron</p>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        val tab = onMain { windows.store.open(url = address, window = first.id) }
        loads(tab, address)
        chip()
        eventually("kept") { true.takeIf { kept() == listOf(address) } }

        val _ = first.open("ibis")
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.editFavorites")
        pressInSheet("favoriteRow")
        eventually("the page comes in the tab on screen") { true.takeIf { windows.store.selectedTabID(first.id)?.let { tab(it).state.value.address } == address } }
        eventually("and the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
        loads(onMain { windows.store.selectedTabID(first.id)!! }, address)

        chip()
        eventually("let go") { true.takeIf { kept().isEmpty() } }
        assertEquals(1, onMain { windows.store.windows.size })
    }

    /** Android makes the window anew while a name is being typed: the question is back with it, for the same row. */
    @Test fun aNameHalfTypedOutlivesTheWindow() {
        runBlocking { services.core().main.addFavorite("https://heron.example/", "Heron") }
        typesEgret()
        val _ = first.madeAnew()
        says("Egret")
        pressInSheet("android:id/button1")
        eventually("saved") { true.takeIf { runBlocking { services.core().main.favorites().map { it.title } } == listOf("Egret") } }
    }

    /** Its profile is deleted under the question, and the window goes on with Personal, where a row of the same number stands: that one is not renamed. */
    @Test fun aNameHalfTypedStaysInItsProfile() {
        val work = onMain { checkNotNull(windows.store.addProfile("Birds")) }
        try {
            runBlocking {
                val own = checkNotNull(services.core().databases.database(work))
                val main = services.core().main
                var (here, there) = listOf(own, main).map { checkNotNull(it.addFavorite("https://heron.example/", "Heron").id) }
                // Numbers only go up: the lower one is made again until both are the same.
                while (here != there) {
                    val behind = if (here < there) own else main
                    behind.removeFavorite("https://heron.example/")
                    val next = checkNotNull(behind.addFavorite("https://heron.example/", "Heron").id)
                    if (here < there) here = next else there = next
                }
            }
            val _ = onMain { windows.store.open(window = first.id, profile = work) }
            typesEgret()
            val _ = onMain { windows.store.deleteProfile(work) }
            val _ = first.madeAnew()
            // No question lies over the list, and the next one begins with the row's own name.
            opensTheQuestion()
            says("Heron")
        } finally { onMain { val _ = windows.store.deleteProfile(work) } }
    }

    /** A profile that is not known cannot be read: that is no answer, and not "no favorite". */
    @Test fun marksThatCannotBeReadAreNotKnown() {
        val said = ArrayList<PageMarks?>()
        onMain { services.marks(HeldPage("https://heron.example/", null, null)) { said += it } }
        eventually("an answer") { true.takeIf { said.size == 1 } }
        assertEquals(listOf<PageMarks?>(null), said)
    }

    private fun field() = checkNotNull(waitFor {
        automation.clearCache()
        automation.rootInActiveWindow?.all()?.firstOrNull { it.viewIdResourceName == "android:id/edit" }
    }) { "no question" }
    private fun says(text: String) { val _ = checkNotNull(waitFor { true.takeIf { "${field().text}" == text } }) { "the question says ${field().text}" } }

    /** Until the list is drawn for editing, a tap on a row opens its page. Then the button that began it is gone. */
    private fun opensTheQuestion() {
        pressInSheet("favorites.edit")
        checkNotNull(waitFor { automation.clearCache(); true.takeIf { automation.rootInActiveWindow?.all()?.none { it.viewIdResourceName == "favorites.edit" } == true } }) { "the list is not edited" }
        pressInSheet("favoriteRow")
    }

    /** In the question about the first row, which stays open. */
    private fun typesEgret() {
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.editFavorites")
        opensTheQuestion()
        check(field().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Egret") }))
        says("Egret")
    }

    private fun chip() {
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.favorite")
        eventually("the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
    }
}
