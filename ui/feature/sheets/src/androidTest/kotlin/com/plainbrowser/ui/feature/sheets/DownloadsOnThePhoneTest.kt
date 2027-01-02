package com.plainbrowser.ui.feature.sheets

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsOnThePhoneTest : ScreenOnThePhone("downloads", rows = "downloadRow") {
    private fun id(at: Int) = UUID(0, at.toLong())
    private val finished = DownloadLine(id(1), "heron.pdf", DownloadLine.State.Finished, 2_400_000, 2_400_000, canOpen = true, canDeleteFile = true, type = "application/pdf")
    private val some = listOf(
        finished, DownloadLine(id(2), "a-photograph-of-a-heron-with-a-very-long-name-at-the-coast.jpg", DownloadLine.State.Finished, 812_000, 812_000, canOpen = true, canDeleteFile = true, type = "image/jpeg"),
        DownloadLine(id(3), "form.csv", DownloadLine.State.OnlyInPage), DownloadLine(id(4), "ibis.zip", DownloadLine.State.Failed, canRetry = true),
        DownloadLine(id(5), "stork.mp3", DownloadLine.State.Cancelled, canRetry = true), DownloadLine(id(6), "crane.mp4", DownloadLine.State.Running, 3_000_000, 10_000_000),
    )

    private inner class Store(lines: List<DownloadLine>?) : DownloadList {
        override val lines = MutableStateFlow(lines)
        override suspend fun look() { asked += "look" }
        override fun clear() { lines.value = lines.value!!.filter { it.state == DownloadLine.State.Running } }
        override fun cancel(id: UUID) { lines.value = lines.value!!.map { if (it.id == id) it.copy(state = DownloadLine.State.Cancelled, canRetry = true) else it } }
        override fun retry(id: UUID) { lines.value = lines.value!!.map { if (it.id == id) it.copy(state = DownloadLine.State.Running, canRetry = false) else it } }
        override fun deleteFile(id: UUID) { lines.value = lines.value!!.filter { it.id != id } }
    }

    private var hasApp = true
    private val leads = object : DownloadActions {
        override suspend fun open(id: UUID) = hasApp.also { asked += "open ${id.leastSignificantBits}" }
        override suspend fun share(id: UUID) { asked += "share ${id.leastSignificantBits}" }
        override fun showInFiles() { asked += "files" }
        override fun done() { asked += "done" }
    }
    private fun heard() = onMain { asked.toList().also { asked.clear() } }

    private fun inSheet(store: Store = Store(some), isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) =
        inSheet(isDark, isPrivate, language, fontScale, { place, menu -> downloadsSheet(place, "downloads", menu, store, leads) }, test)

    private fun names() = byId("downloadRow").mapNotNull { row -> row.all().mapNotNull { it.text?.toString() }.firstOrNull() }
    /** A row that is no button has its menu on its words. */
    private fun hold(name: String) = assertTrue((generateSequence(row(name)) { it.parent } + row(name).all()).first { it.isLongClickable }.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))

    @Test fun theNewestStandsAboveAndEachSaysHowItIs() = inSheet { activity ->
        assertEquals(listOf("crane.mp4", "stork.mp3", "ibis.zip", "form.csv"), names().take(4))
        val said = said()
        for (words in listOf("3 MB of 10 MB", "Cancelled", "Failed", "Download this again from its page.", "2.4 MB", "812 KB", "Clear List", "Done", "Show in Files")) assertTrue("$words in $said", words in said)
        assertEquals(listOf("look"), heard())
        picture(activity, "light")
    }

    /** The iPhone's rows are 77, 74 and 70 to 71 pt high. */
    @Test fun aRowIsAsHighAsTheIPhonesAndItsButtonAsLargeAsAFinger() = inSheet { activity ->
        val dp = activity.resources.displayMetrics.density
        fun high(name: String) = Rect().also(row(name)::getBoundsInScreen).height() / dp
        val heights = listOf("crane.mp4", "stork.mp3", "ibis.zip", "heron.pdf").map(::high)
        for ((want, real) in listOf(77.5f, 74f, 74f, 70.5f).zip(heights)) assertEquals("$heights", want, real, 1f)
        val button = Rect().also(row("ibis.zip").all().first { "${it.contentDescription}" == "Retry Download" }::getBoundsInScreen)
        assertEquals(listOf(48f, 48f), listOf(button.width() / dp, button.height() / dp).map { Math.round(it).toFloat() })
    }

    @Test fun aTapOpensAFileAndNothingElse() = inSheet { _ ->
        assertTrue(row("heron.pdf").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertFalse("no button", row("ibis.zip").isClickable)
        val place = Rect().also(row("ibis.zip")::getBoundsInScreen)
        tapOn(place.left + place.width() / 3, place.centerY())
        frames()
        assertEquals(listOf("look", "open 1"), heard())
    }

    @Test fun aFileThatNoAppOpensSaysSo() {
        hasApp = false
        inSheet { activity ->
            assertTrue(row("heron.pdf").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            has("No app can open this file.")
            picture(activity, "no-app")
            press("OK")
            hasNot("No app can open this file.")
        }
    }

    @Test fun cancelAndRetryStandInTheRow() = inSheet { _ ->
        press("Cancel Download")
        until("no download runs") { words("Cancel Download").isEmpty() }
        assertTrue(row("ibis.zip").all().first { "${it.contentDescription}" == "Retry Download" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        has("Starting…")
    }

    @Test fun theMenuHasWhatTheRowCanDo() = inSheet { activity ->
        hold("heron.pdf")
        has("Delete File")
        picture(activity, "menu")
        press("Share")
        until("the menu is gone") { words("Delete File").isEmpty() }
        hold("ibis.zip")
        press("Retry")
        has("Starting…")
        assertEquals(listOf("look", "share 1"), heard())
    }

    @Test fun aFileIsDeletedOnceThePersonSaysSo() = inSheet { activity ->
        for (isSure in listOf(false, true)) {
            hold("heron.pdf")
            press("Delete File")
            has("Delete “heron.pdf”?")
            has("The file is removed from Files.")
            picture(activity, "question")
            // It has no Cancel: a touch beside it is the way out.
            if (isSure) press("Delete File") else activity.resources.displayMetrics.run { tapOn(widthPixels / 2, heightPixels * 9 / 10) }
            hasNot("The file is removed from Files.")
            if (!isSure) has("heron.pdf")
        }
        hasNot("heron.pdf")
    }

    @Test fun aSwipeAsksToo() = inSheet { activity ->
        // Its words leave the screen with it.
        val place = Rect().also(row("heron.pdf")::getBoundsInScreen)
        drags(row("heron.pdf"), -0.25f)
        frames()
        picture(activity, "swiped")
        val width = activity.resources.displayMetrics.widthPixels
        tapOn(width - width / 10, place.centerY())
        has("Delete “heron.pdf”?")
    }

    /** With a finger, on the file's sign and on the empty end. TalkBack finds the menu once. */
    @Test fun aRowIsHeldAnywhere() = inSheet(Store(some.map { if (it.id == finished.id) it.copy(canOpen = false) else it })) { activity ->
        val density = activity.resources.displayMetrics.density
        fun place(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        val above = place(row("crane.mp4")).top - 20 * density
        for ((name, item, button) in listOf(Triple("ibis.zip", "Retry", "downloads.retry"), Triple("crane.mp4", "Cancel Download", "downloads.cancel"), Triple("heron.pdf", "Show in Files", null), Triple("a-photograph-of-a-heron-with-a-very-long-name-at-the-coast.jpg", "Open", null))) {
            val row = row(name)
            assertEquals("$name has one menu", 1, row.all().count { it.isLongClickable })
            val whole = place(row)
            val end = button?.let { id -> place(row.all().single { it.viewIdResourceName == id }).left } ?: whole.right
            for (x in listOf(whole.left + 28 * density, end - 10 * density)) {
                val before = words(item).size
                goes(x, whole.exactCenterY(), x, whole.exactCenterY()) { until("$item of $name at $x") { words(item).size > before } }
                assertTrue("the lift chooses nothing", words(item).size > before)
                // Beside it, over the list.
                goes(4 * density, above, 4 * density, above)
                until("the menu of $name is gone") { words(item).size == before }
            }
        }
        assertEquals(listOf("look"), heard())
    }

    /** Its tab has been closed. */
    @Test fun aMenuDoesNotOfferWhatIsNoMore() {
        val store = Store(some)
        inSheet(store) { _ ->
            hold("ibis.zip")
            has("Retry")
            store.lines.value = some.map { it.copy(canRetry = false) }
            hasNot("Retry")
        }
    }

    /** What a lock hides takes its menu and its question along, and does not ask again when it is back. */
    @Test fun aRowThatGoesTakesItsMenuAndItsQuestion() {
        val store = Store(some)
        val without = some - finished
        inSheet(store) { _ ->
            hold("heron.pdf")
            has("Delete File")
            store.lines.value = without
            hasNot("Delete File")
            hasNot("heron.pdf")
            store.lines.value = some
            hold("heron.pdf")
            press("Delete File")
            has("The file is removed from Files.")
            store.lines.value = without
            hasNot("The file is removed from Files.")
            store.lines.value = some
            has("heron.pdf")
            frames()
            assertTrue(words("The file is removed from Files.").isEmpty())
        }
    }

    /** Nobody can say which file it is. */
    @Test fun aRowWithoutAFileLeadsNowhere() = inSheet(Store(listOf(finished.copy(canOpen = false, canDeleteFile = false)))) { _ ->
        val row = row("heron.pdf")
        assertFalse("no button", row.isClickable)
        hold("heron.pdf")
        has("Show in Files")
        assertTrue(words("Open").isEmpty() && words("Share").isEmpty() && words("Delete File").isEmpty())
    }

    @Test fun whatIsSpokenBesideTheWords() {
        val unknown = DownloadLine(id(7), "egret.zip", DownloadLine.State.Running, 3_000_000, null)
        inSheet(Store(some + unknown)) { _ ->
            assertEquals("Removes the rows. The files stay in Files.", "${byId("downloads.clear").single().stateDescription}")
            assertEquals("Opens the Downloads folder in the Files app", "${byId("downloads.showInFiles").single().stateDescription}")
            for (name in listOf("egret.zip", "crane.mp4")) assertTrue("each step of $name would be spoken", row(name).all().none { it.rangeInfo != null })
        }
    }

    /** Twice a second the bytes of one file move. */
    @OptIn(InternalComposeTracingApi::class)
    @Test fun oneOfFiveHundredIsDrawnAnewAlone() {
        val many = List(499) { finished.copy(id = id(100 + it), name = "heron $it.pdf") } + some.last()
        val store = Store(many)
        inSheet(store) { _ ->
            val drawn = ArrayList<String>()
            var counts = false
            onMain {
                Composer.setTracer(object : CompositionTracer {
                    override fun isTraceInProgress() = counts
                    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { drawn += info.substringBefore(" (").substringAfterLast('.') }
                    override fun traceEventEnd() = Unit
                })
                counts = true
            }
            try {
                for (bytes in listOf(4_000_000L, 5_000_000L, 6_000_000L)) {
                    onMain { store.lines.value = many.dropLast(1) + many.last().copy(bytes = bytes) }
                    has("${bytes / 1_000_000} MB of 10 MB")
                }
            } finally { onMain { counts = false } }
            val rows = onMain { drawn.groupingBy { it }.eachCount() }
            assertEquals("$rows", listOf(3, 3), listOf(rows["FileLine"], rows["FileWords"]))
        }
    }

    @Test fun clearLeavesWhatRuns() = inSheet { _ ->
        press("Clear List")
        until("the running one alone") { names() == listOf("crane.mp4") }
        until("no Clear") { words("Clear List").isEmpty() }
    }

    /** Before the list is read nobody knows that there is nothing. */
    @Test fun anEmptyListSaysWhatComesHere() {
        val store = Store(null)
        inSheet(store) { activity ->
            assertTrue(words("Files you download show up here.").isEmpty())
            store.lines.value = emptyList()
            has("Files you download show up here.")
            assertTrue(words("Show in Files").isEmpty())
            picture(activity, "empty")
        }
    }

    @Test fun showInFilesAndDone() = inSheet { _ ->
        press("Show in Files")
        press("Done")
        assertEquals(listOf("look", "files", "done"), heard())
    }

    @Test fun itsOtherLooks() {
        inSheet(isDark = true) { picture(it, "dark") }
        inSheet(isPrivate = true) { picture(it, "private") }
        inSheet(language = "es-ES") { picture(it, "spanish") }
        inSheet(fontScale = 2f) { picture(it, "large-text") }
    }
}
