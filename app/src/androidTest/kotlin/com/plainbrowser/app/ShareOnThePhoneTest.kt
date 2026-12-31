package com.plainbrowser.app

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.SharedInput
import com.plainbrowser.core.browsercore.SharedPage
import com.plainbrowser.core.storage.ImportedFavorites
import com.plainbrowser.core.storage.ShareAnswer
import com.plainbrowser.core.storage.ShareListAnswer
import com.plainbrowser.core.storage.SharePlace
import com.plainbrowser.core.storage.addFavorite
import com.plainbrowser.core.storage.favorites
import com.plainbrowser.core.storage.readingList
import com.plainbrowser.core.storage.removeFavorite
import com.plainbrowser.core.storage.removeFromReadingList
import com.plainbrowser.platform.strings.R as Words
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The card in another app's share sheet. That it comes from another app, and what Recents shows of it, is `ShareTests` in `:uitests`. */
@RunWith(AndroidJUnit4::class)
class ShareOnThePhoneTest {
    private val context get() = instrumentation.targetContext
    private val services get() = (context.applicationContext as PlainApplication).services
    private lateinit var window: BrowserActivity
    private lateinit var saveShared: suspend (SharedPage, SharePlace) -> ShareAnswer
    private val saves = ArrayList<SharePlace>()
    private val link = "https://heron.example/a"

    @Before fun begin() {
        // The first window makes the process an isolated run.
        window = launch()
        saveShared = services.saveShared
        onMain { services.saveShared = { page, place -> saves += place; saveShared(page, place) } }
        runBlocking { store().run { favorites().forEach { removeFavorite(it.url) }; readingList().forEach { removeFromReadingList(it.url) } } }
    }

    @After fun end() {
        onMain { services.saveShared = saveShared; services.browserAsked = null }
        shown?.let { onMain { it.finishAndRemoveTask() } }
        window.end()
    }

    private var shown: ShareActivity? = null
    private fun intent(text: String?, title: String? = null) =
        Intent(Intent.ACTION_SEND, null, context, ShareActivity::class.java).setType("text/plain").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)

    private fun share(text: String?, title: String? = null, more: Intent.() -> Unit = {}): ShareActivity {
        val activity = instrumentation.startActivitySync(intent(text, title).apply(more)) as ShareActivity
        shown = activity
        eventually("the card") { true.takeIf { activity.sheet.isOpen } }
        return activity
    }

    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence { yield(this@all); for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) } }
    private fun nodes(): List<AccessibilityNodeInfo> {
        automation.clearCache()
        return automation.rootInActiveWindow?.takeIf { it.packageName == context.packageName }?.all()?.toList().orEmpty()
    }
    private fun texts() = nodes().mapNotNull { it.text?.toString() }
    private fun saying(id: Int) = context.getString(id).let { words -> waitFor { true.takeIf { words in texts() } } != null }

    private fun button(id: Int) = button(context.getString(id))
    private fun button(words: String): AccessibilityNodeInfo {
        return checkNotNull(waitFor { nodes().firstOrNull { node -> node.isClickable && node.all().any { "${it.text}" == words } } }) { "no button $words: ${texts()}" }
    }
    private fun tap(id: Int) = tap(context.getString(id))
    private fun tap(words: String) = check(button(words).performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "no tap on $words" }

    private val later = Words.string.s_read_later_14a22988
    private val favorite = Words.string.s_add_to_favorites_2461cfb0

    private suspend fun store() = services.core().main
    private fun toRead() = runBlocking { store().readingList().map { it.url to it.title } }
    private fun favorites() = runBlocking { store().favorites().map { it.url to it.title } }
    private fun gone(activity: Activity) = eventually("the card has gone") { true.takeIf { activity.isDestroyed } }

    @Test fun eachPlaceSavesAndTheCardGoes() {
        var engine = 0
        onMain { services.browserAsked = { engine++ } }
        val first = share(link, "The heron")
        assertTrue(saying(later) && saying(favorite))
        assertTrue("a window without a style of its own is moved by Android", onMain { first.window.attributes.windowAnimations } != 0)
        assertTrue("${texts()}", listOf("The heron", "heron.example").all { it in texts() })
        tap(later)
        assertTrue("it says where", saying(Words.string.s_added_to_reading_list_7fed6aa9))
        gone(first)
        assertEquals(listOf(link to "The heron"), toRead())
        assertEquals(emptyList<Any>(), favorites())
        val second = share(link)
        tap(favorite)
        assertTrue("it says where", saying(Words.string.s_added_to_favorites_6f9845c7))
        gone(second)
        assertEquals(listOf(link to null), favorites())
        assertEquals("nobody asks for the engine", 0, engine)
    }

    @Test fun cancelAndBackSaveNothing() {
        val first = share(link)
        tap(Words.string.s_cancel_19766ed6)
        gone(first)
        val second = share(link)
        onMain { second.onBackPressedDispatcher.onBackPressed() }
        gone(second)
        assertEquals(emptyList<Any>(), saves)
    }

    /** No line says why there is no button. */
    @Test fun whatCannotBeKeptHasNoButtons() {
        for (text in listOf("only words", "mailto:a@b.c", "file:///data/a", "https:///a", "https://heron.example/".padEnd(65_537, 'a'), "javascript:alert(1)")) {
            val card = share(text)
            assertTrue("Cancel", saying(Words.string.s_cancel_19766ed6))
            assertFalse(text.take(30), onMain { card.card.canSave })
            assertFalse("${texts()}", context.getString(later) in texts())
            onMain { card.sheet.close() }
            gone(card)
        }
    }

    @Test fun nothingUsableSaysSo() {
        for (more in listOf<Intent.() -> Unit>({ removeExtra(Intent.EXTRA_TEXT) }, { action = Intent.ACTION_VIEW }, { putExtra(Intent.EXTRA_TEXT, 7) })) {
            val card = share(null, more = more)
            assertTrue("${texts()}", saying(Words.string.s_plain_can_send_links_and_text_78bc6eef))
            onMain { card.finish() }
            gone(card)
        }
    }

    @Test fun twoTapsSaveOnce() {
        val card = share(link)
        val button = button(later)
        button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        gone(card)
        assertEquals(listOf(SharePlace.ReadingList), saves)
    }

    /** Both buttons stay, and the same one tries again. While it saves the card cannot be closed. */
    @Test fun aFullDiskAndAnotherTry() {
        val answers = List(3) { CompletableDeferred<ShareAnswer>() }
        onMain { services.saveShared = { _, place -> saves += place; answers[saves.size - 1].await() } }
        val card = share(link)
        tap(later)
        eventually("it saves") { true.takeIf { card.card.isSaving } }
        assertFalse("it stays", onMain { card.sheet.askToClose() })
        answers[0].complete(ShareAnswer.DiskFull)
        assertTrue(saying(Words.string.s_couldnt_save_this_free_up_space_then_try_1dfd1128))
        tap(later)
        answers[1].complete(ShareAnswer.Failed)
        assertTrue(saying(Words.string.s_couldnt_save_this_try_again_8ceac343))
        tap(favorite)
        answers[2].complete(ShareAnswer.Added)
        gone(card)
        assertEquals(listOf(SharePlace.ReadingList, SharePlace.ReadingList, SharePlace.Favorites), saves)
    }

    /** The screen is made anew after its page was stored and before that is safe; the person takes the page away; Try Again brings nothing back. */
    @Test fun madeAnewItStoresNothingTwice() {
        var isSafe = false
        onMain { services.saveShared = { page, place -> saveShared(page, place).let { if (isSafe) it else ShareAnswer.Failed } } }
        val first = share(link)
        tap(later)
        assertTrue(saying(Words.string.s_couldnt_save_this_try_again_8ceac343))
        val second = anew(first)
        assertNull("it saves nothing by itself", onMain { second.card.saved })
        assertEquals(1, toRead().size)
        runBlocking { store().removeFromReadingList(link) }
        isSafe = true
        tap(later)
        gone(second)
        assertEquals(emptyList<Any>(), toRead())
    }

    private val addTwo get() = context.getString(Words.string.s_share_addtofavorites_f68d4154, 2)
    private val list = "1. $link\n2. https://egret.example/"

    /** One button with their number, and what came of them: one of the two was there before. */
    @Test fun aListGoesToTheFavorites() {
        runBlocking { store().addFavorite(link, "Mine") }
        val card = share(list, "Tabs")
        assertTrue("${texts()}", waitFor { true.takeIf { addTwo in texts() } } != null)
        assertFalse(context.getString(later) in texts())
        tap(addTwo)
        val words = "${context.getString(Words.string.s_added_542bf2c0, counted(Words.plurals.s_favorites_2436348d))} ${counted(Words.plurals.s_were_already_in_plain_5f180838)}"
        assertTrue("$words: ${texts()}", waitFor { true.takeIf { words in texts() } } != null)
        gone(card)
        assertEquals(listOf(link to "Mine", "https://egret.example/" to null), favorites())
        assertEquals(emptyList<Any>(), toRead())
    }

    private fun counted(plural: Int) = context.resources.getQuantityString(plural, 1, 1)

    /** As for a page: the first try's numbers are what is said in the end, and nothing comes back. */
    @Test fun aListMadeAnewIsNotStoredTwice() {
        val saveList = services.saveSharedList
        var isSafe = false
        onMain { services.saveSharedList = { share, urls -> saveList(share, urls).let { if (isSafe) it else ShareListAnswer(ShareAnswer.Failed, it.favorites) } } }
        try {
            val first = share(list)
            tap(addTwo)
            assertTrue(saying(Words.string.s_couldnt_save_this_try_again_8ceac343))
            val second = anew(first)
            runBlocking { store().removeFavorite(link) }
            isSafe = true
            tap(addTwo)
            eventually("the first numbers") { true.takeIf { second.card.counted == ImportedFavorites(2, 0) } }
            gone(second)
            assertEquals(listOf("https://egret.example/" to null), favorites())
        } finally { onMain { services.saveSharedList = saveList } }
    }

    private fun anew(first: ShareActivity): ShareActivity {
        val monitor = instrumentation.addMonitor(ShareActivity::class.java.name, null, false)
        onMain { first.recreate() }
        val second = checkNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10_000)) as ShareActivity
        shown = second
        eventually("the card is back") { true.takeIf { second.sheet.isOpen && second.card.canSave } }
        return second
    }

    @Test fun aSecondShareTakesTheCard() {
        val card = share(link)
        val other = "https://egret.example/"
        onMain { context.startActivity(intent(other, "The egret")) }
        eventually("the other link") { true.takeIf { (card.card.input as? SharedInput.Link)?.url == other && card.sheet.isOpen } }
        tap(favorite)
        gone(card)
        assertEquals(listOf(other to "The egret"), favorites())
    }

    /** What is being saved when the next share comes is saved, and the new card says nothing of it. */
    @Test fun aSecondShareWhileTheFirstIsSaved() {
        val wait = CompletableDeferred<Unit>()
        onMain { services.saveShared = { page, place -> withContext(NonCancellable) { wait.await(); saveShared(page, place) } } }
        val card = share(link)
        tap(later)
        eventually("it saves") { true.takeIf { card.card.isSaving } }
        onMain { context.startActivity(intent("https://egret.example/")) }
        eventually("the other link") { true.takeIf { (card.card.input as? SharedInput.Link)?.host == "egret.example" && !card.card.isSaving } }
        wait.complete(Unit)
        checkNotNull(waitFor { true.takeIf { toRead().size == 1 } }) { "the first is kept" }
        assertEquals(link, toRead().single().first)
        assertNull(onMain { card.card.saved })
        assertTrue(onMain { card.sheet.isOpen && card.card.canSave })
    }

    /** The other app is gone behind it, so nobody would find it again. */
    @Test fun aPersonWhoGoesHomeLeavesNoCard() {
        val card = share(link)
        checkOursInFront()
        automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        gone(card)
        comeToFront(window)
    }

    /** A card is no window of Plain's, and brings none. */
    @Test fun noWindowComesOfIt() {
        val before = onMain { windows.store.windows.map { it.id } }
        val card = share(link)
        assertEquals(before, onMain { windows.store.windows.map { it.id } })
        assertTrue(ShareActivity::class.java.name in noWindows && ShareActivity::class.java.name !in doors)
        onMain { card.sheet.close() }
        gone(card)
    }
}
