package com.plainbrowser.app

import android.app.Activity
import android.app.Instrumentation.ActivityMonitor
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.SavedPage
import com.plainbrowser.core.storage.keepShared
import com.plainbrowser.core.storage.readingList
import com.plainbrowser.core.storage.removeFromReadingList
import com.plainbrowser.core.storage.saveForLater
import com.plainbrowser.platform.strings.R as Words
import kotlin.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Read Later keeps the page on screen with its title; opened from the list it is read, and what another app shares comes into the open list. */
@RunWith(AndroidJUnit4::class)
class ReadingListInAWindowTest : PagesTest(hasFieldSheet = false) {
    private val store get() = runBlocking { services.core().main }
    private fun kept() = runBlocking { store.readingList().map { Triple(it.url, it.title, it.isRead) } }
    /** The store is the test installation's, and other cases begin with an empty list. */
    @After fun forget() = runBlocking { for ((url) in kept()) store.removeFromReadingList(url) }

    @Test fun aPageIsKeptAndReadOnceItIsOpened() = HapticsOnThePhoneTest.Site("<!doctype html><title>heron</title><p>heron</p>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        loads(onMain { windows.store.open(url = address, window = first.id) }, address)
        chip()
        eventually("kept", ::kept) { true.takeIf { kept() == listOf(Triple(address, "heron", false)) } }

        val _ = first.open("ibis")
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.readingList")
        pressInSheet("readingListRow")
        eventually("read", ::kept) { true.takeIf { kept().single().third } }
        eventually("the list has gone") { true.takeIf { !first.screen.isSheetOpen } }
        loads(onMain { windows.store.selectedTabID(first.id)!! }, address)

        chip()
        val _ = eventually("taken out", ::kept) { true.takeIf { kept().isEmpty() } }
    }

    /** Android makes the window anew under the open sheet, as when a phone is unfolded: it is back whole, and its chip works. */
    @Test fun theChipIsThereInAWindowMadeAnew() = HapticsOnThePhoneTest.Site("<!doctype html><title>heron</title><p>heron</p>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        loads(onMain { windows.store.open(url = address, window = first.id) }, address)
        first.clearForPage()
        first.openSheet()
        val _ = first.madeAnew()
        pressInSheet("menu.readLater")
        val _ = eventually("kept", ::kept) { true.takeIf { kept() == listOf(Triple(address, "heron", false)) } }
    }

    @Test fun shareTakesTheTitleThatCameInSince() = renamedUnderTheSheet {
        val sent = mutableListOf<Intent>()
        // Takes the place of Android's sheet, which would stay open over the next case.
        val monitor = object : ActivityMonitor() {
            override fun onStartActivity(intent: Intent) = ActivityResult(Activity.RESULT_CANCELED, null).takeIf { intent.action == Intent.ACTION_CHOOSER }?.also { sent += intent }
        }
        instrumentation.addMonitor(monitor)
        try {
            pressInSheet("menu.share")
            eventually("shared") { sent.firstOrNull() }
        } finally { instrumentation.removeMonitor(monitor) }
        val send = sent.single().getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(listOf("egret", "egret"), listOf(Intent.EXTRA_TITLE, Intent.EXTRA_SUBJECT).map(send::getStringExtra))
    }

    @Test fun readLaterKeepsTheTitleThatTheSheetOpenedWith() = renamedUnderTheSheet { address ->
        pressInSheet("menu.readLater")
        val _ = eventually("kept", ::kept) { true.takeIf { kept() == listOf(Triple(address, "heron", false)) } }
    }

    /** The page "heron" calls itself "egret" while the sheet is open over it. */
    private fun renamedUnderTheSheet(work: (String) -> Unit) = HapticsOnThePhoneTest.Site("<!doctype html><title>heron</title><p>heron</p>").use { site ->
        assumePagesOpen()
        val address = "http://127.0.0.1:${site.port}/"
        val tab = onMain { windows.store.open(url = address, window = first.id) }
        loads(tab, address)
        fun title() = windows.store.tabs[tab]?.title.orEmpty()
        eventually("its title", ::title) { true.takeIf { title() == "heron" } }
        first.clearForPage()
        first.openSheet()
        onMain { (first.web as WebView).evaluateJavascript("document.title = 'egret'", null) }
        eventually("its new title", ::title) { true.takeIf { title() == "egret" } }
        work(address)
    }

    @Test fun aSharedPageComesIntoTheOpenList() {
        val _ = first.open("ibis")
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.readingList")
        checkNotNull(waitFor { automation.clearCache(); automation.rootInActiveWindow?.all()?.firstOrNull { it.viewIdResourceName == "readingList" } }) { "no list" }
        runBlocking { val _ = store.keepShared("https://heron.invalid/", "Herons", Clock.System.now()) }
        checkNotNull(waitFor { automation.clearCache(); automation.rootInActiveWindow?.all()?.firstOrNull { "${it.text}" == "Herons" } }) { "the shared page did not come" }
    }

    @Test fun theListIsThatOfTheWindowsProfile() {
        val birds = onMain { checkNotNull(windows.store.addProfile("Birds")) }
        try {
            val own = runBlocking { checkNotNull(services.core().databases.database(birds)) }
            val pages = listOf("Herons", "Egrets")
            runBlocking {
                for (title in pages) own.saveForLater(SavedPage("https://${title.lowercase()}.invalid/", title))
                store.saveForLater(SavedPage("https://ibises.invalid/", "Ibises"))
            }
            fun there() = runBlocking { own.readingList().associate { it.title to it.isRead } }
            val main = kept()
            val _ = onMain { windows.store.open(window = first.id, profile = birds) }
            first.clearForPage()
            first.openSheet()
            pressInSheet("menu.readingList")
            shows(pages)
            acts("Herons", Words.string.s_mark_read_99455486)
            eventually("read", ::there) { true.takeIf { there() == mapOf("Herons" to true, "Egrets" to false) } }
            val _ = first.madeAnew()
            shows(pages)
            acts("Herons", Words.string.s_delete_e2d0a549)
            eventually("deleted", ::there) { true.takeIf { there() == mapOf("Egrets" to false) } }
            shows(listOf("Egrets"))
            assertEquals("Personal's is as it was", main, kept())
        } finally { onMain { val _ = windows.store.deleteProfile(birds) } }
    }

    private fun row(title: String): AccessibilityNodeInfo? {
        automation.clearCache()
        return automation.rootInActiveWindow?.all()?.firstOrNull { row -> row.viewIdResourceName == "readingListRow" && row.all().any { "${it.text}" == title } }
    }
    private fun shows(pages: List<String>) {
        fun shown() = listOf("Herons", "Egrets", "Ibises").filter { row(it) != null }
        val _ = checkNotNull(waitFor { true.takeIf { shown() == pages } }) { "the list has ${shown()}" }
    }
    /** As TalkBack does it, without a swipe. */
    private fun acts(title: String, name: Int) {
        val label = first.getString(name)
        val row = checkNotNull(waitFor { generateSequence(row(title)) { it.parent }.firstOrNull { node -> node.actionList.any { "${it.label}" == label } } }) { "no $label for $title" }
        check(row.performAction(row.actionList.first { "${it.label}" == label }.id))
    }

    private fun chip() {
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.readLater")
        eventually("the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
    }
}
