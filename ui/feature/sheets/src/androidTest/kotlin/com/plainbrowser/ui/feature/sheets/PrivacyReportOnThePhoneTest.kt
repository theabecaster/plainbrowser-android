package com.plainbrowser.ui.feature.sheets

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PageTrackers
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.browsercore.PrivacyReportSummary.Entry
import java.io.IOException
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivacyReportOnThePhoneTest : ScreenOnThePhone("privacyReport", rows = "privacyReport.tracker") {
    private val long = List(12) { "a-long-name-of-a-host-$it.cdn.doubleclick.example" }
    private val trackers = PageTrackers(mapOf("doubleclick.example" to long.toSet(), "ads.example" to setOf("ads.example")))
    private val days = PrivacyReportSummary(1234, 2, listOf(Entry("ads.example", 2), Entry("doubleclick.example", 1)), listOf(Entry("news.example", 1234), Entry("a-site-whose-name-is-far-too-long-for-one-line-of-a-phone.example", 1)))
    @Volatile private var answer: () -> PrivacyReportSummary = { days }
    private val store = object : PrivacyReportStore {
        override suspend fun report() = answer()
        override fun changes() = flowOf(0)
    }

    private fun inSheet(isDark: Boolean = false, isPrivate: Boolean = false, language: String = "en-US", fontScale: Float = 1f, test: (ComponentActivity) -> Unit) = inSheet(
        isDark, isPrivate, language, fontScale,
        { place, menu -> privacyReportSheet(place, "privacyReport", menu, PageTrackersReport(PageReport("news.example", trackers, isPrivate)) { PrivacyReportModel(store, scope) }, actions::done) }, test,
    )

    /** At the largest text the hosts of a tracker fill more than a screen, and the way to the days is below them. */
    private fun opensDays() = assertTrue(
        waitFor("the way to the days") {
            byId("privacyReport.last30Days").firstOrNull() ?: null.also { nodes().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
        }.performAction(AccessibilityNodeInfo.ACTION_CLICK),
    )

    @Test fun aPageSaysWhatWasStoppedAndLeadsToTheDays() = inSheet { activity ->
        for (text in listOf("Privacy Report", "news.example", "ads.example", "doubleclick.example", long.sorted().joinToString(", "), "Last 30 Days", "1,234 trackers")) has(text)
        // Two lines and no more, whatever it says to TalkBack.
        val density = activity.resources.displayMetrics.density
        assertTrue(Rect().also(row("doubleclick.example")::getBoundsInScreen).height() < 110 * density)
        opensDays()
        for (text in listOf("Trackers Blocked", "1,234", "Sites", "2 sites", "1 site", "1 tracker")) has(text)
        // One stop of TalkBack for a name and its value.
        fun stop(text: String) = words(text).first().run { generateSequence(this) { it.parent }.firstOrNull { it.isScreenReaderFocusable } }
        assertTrue(listOf("Trackers Blocked" to "1,234", "ads.example" to "2 sites").all { (name, value) -> stop(name).let { it != null && it == stop(value) } })
        fun place(text: String) = Rect().also(words(text).first()::getBoundsInScreen)
        assertTrue("one line for both", place("2 sites").top < place("ads.example").bottom)
        assertTrue("a name that needs the room has its count under it", place("1 tracker").top >= place(days.sites[1].name).bottom)
        press("Back")
        hasNot("Trackers Blocked")
        press("Done")
        assertEquals(listOf("done"), onMain { asked.toList() })
    }

    @Test fun aPrivateTabHasNoWayToTheDays() = inSheet(isPrivate = true) { activity ->
        has("ads.example")
        assertTrue(words("Last 30 Days").isEmpty())
        picture(activity, "private")
    }

    @Test fun nothingStoppedAndNothingReadAreTwoThings() {
        answer = { throw IOException() }
        inSheet { activity ->
            opensDays()
            has("Plain couldn't load the Privacy Report.")
            frames()
            picture(activity, "failed")
            answer = { PrivacyReportSummary.empty }
            press("Try Again")
            has("No trackers blocked in the last 30 days.")
            hasNot("Plain couldn't load the Privacy Report.")
        }
    }

    /** Each screen by day, by night and at the largest text. */
    @Test fun bothScreensInEveryLook() {
        for ((look, isDark, scale) in listOf(Triple("day", false, 1f), Triple("night", true, 1f), Triple("large", false, 2f))) {
            answer = { days }
            inSheet(isDark = isDark, fontScale = scale) { activity ->
                has("ads.example")
                picture(activity, "page-$look")
                opensDays()
                has("Trackers Blocked")
                frames()
                picture(activity, "days-$look")
            }
            answer = { PrivacyReportSummary.empty }
            inSheet(isDark = isDark, fontScale = scale) { activity ->
                opensDays()
                has("No trackers blocked in the last 30 days.")
                frames()
                picture(activity, "empty-$look")
            }
        }
    }

    @Test fun inSpanish() = inSheet(language = "es", fontScale = 2f) { activity ->
        has("news.example")
        picture(activity, "page-es")
        opensDays()
        has("ads.example")
        frames()
        picture(activity, "days-es")
    }
}
