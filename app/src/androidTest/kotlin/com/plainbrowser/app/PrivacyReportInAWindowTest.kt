package com.plainbrowser.app

import android.view.KeyEvent
import androidx.activity.BackEventCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.privacyReport
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** From a page whose tracker is stopped to its report. The tracker's address never goes out. */
@RunWith(AndroidJUnit4::class)
class PrivacyReportInAWindowTest : PagesTest(hasFieldSheet = false) {
    private fun tracking() = HapticsOnThePhoneTest.Site(Base64.getDecoder().decode(page("ibis").substringAfter("base64,")).decodeToString() + "<script src='https://www.googletagmanager.com/gtm.js?id=GTM-PLAINTEST'></script>", host = HERE)

    private fun opensReport(site: HapticsOnThePhoneTest.Site) {
        val id = first.open("heron")
        first.leaveField()
        onMain { tab(id).load("http://$HERE:${site.port}/") }
        eventually("its tracker is counted") { true.takeIf { tab(id).trackers.value?.all?.hosts?.keys == setOf("googletagmanager.com") } }
        first.openSheet()
        pressInSheet("menu.siteSettings")
        eventually("the menu") { true.takeIf { first.menuRow("menu.privacyReport") != null } }
        assertTrue(onMain { first.menuRow("menu.privacyReport")!!.performClick() })
    }

    private fun shows(id: String) = eventually(id) { true.takeIf { automation.run { clearCache(); rootInActiveWindow?.all()?.any { it.viewIdResourceName == id } == true } } }

    /** Back, also one that the finger held, goes from the days to the page's report. Escape closes the sheet from any screen. */
    @Test fun theWaysBackGoOneScreen(): Unit = tracking().use { site ->
        opensReport(site)
        val back = first.onBackPressedDispatcher
        fun held(progress: Float) = BackEventCompat(0f, 500f, progress, BackEventCompat.EDGE_LEFT)
        val ways = listOf<() -> Unit>(
            { onMain { back.onBackPressed() } },
            { onMain { back.dispatchOnBackStarted(held(0.1f)); back.dispatchOnBackProgressed(held(0.5f)); back.onBackPressed() } },
        )
        for (goesBack in ways) {
            pressInSheet("privacyReport.last30Days")
            shows("privacyReport.days")
            onMain { back.dispatchOnBackStarted(held(0.1f)); back.dispatchOnBackProgressed(held(0.5f)); back.dispatchOnBackCancelled() }
            shows("privacyReport.days")
            goesBack()
            shows("privacyReport.last30Days")
            assertTrue("one screen, and not the sheet", onMain { first.screen.isSheetOpen })
        }
        pressInSheet("privacyReport.last30Days")
        shows("privacyReport.days")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        val _ = eventually("the sheet has gone") { true.takeIf { !first.screen.isSheetOpen } }
    }

    @Test fun thePagesReportOpensFromSiteSettings(): Unit = tracking().use { site ->
        opensReport(site)
        pressInSheet("privacyReport.last30Days")
        pressInSheet("BackButton")
        pressInSheet("sheetDone")
        eventually("the sheet has gone") { true.takeIf { !first.screen.isSheetOpen } }
        val report = runBlocking { services.core().databases.main().privacyReport() }
        assertTrue("$report", report.trackers.any { it.name == "googletagmanager.com" } && report.sites.any { it.name == HERE })
    }

    /** On this device, and counted: the report leaves out `localhost` and 127.0.0.1. */
    private companion object { const val HERE = "127.0.0.2" }
}
