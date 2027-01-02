package com.plainbrowser.app

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Desktop Site in Site Settings: the page comes again as the other one, and the row says which one is there. */
@RunWith(AndroidJUnit4::class)
class DesktopSiteOnThePhoneTest : PagesTest(hasFieldSheet = false) {
    /** Its title says what its server would take the browser for. */
    private fun site() = HapticsOnThePhoneTest.Site("<title>-</title><script>document.title = navigator.userAgent.includes('X11') ? 'desktop' : 'phone'</script>")

    private fun opens(site: HapticsOnThePhoneTest.Site, isPrivate: Boolean = false): TabID {
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = first.id, isPrivate = isPrivate) }
        first.leaveField()
        return id
    }

    private fun shows(id: TabID, title: String, asked: Int, site: HapticsOnThePhoneTest.Site) {
        eventually("the $title page", { "${windows.store.tabs[id]?.title}, ${site.asked.get()}" }) { true.takeIf { windows.store.tabs[id]?.title == title && !tab(id).state.value.isLoading } }
        assertEquals("$title: one load each", asked, site.asked.get())
    }

    /** @param isOn what the row says before */
    private fun switches(isOn: Boolean) {
        first.openSheet()
        pressInSheet("menu.siteSettings")
        val row = eventually("the row") { first.menuRow("menu.desktopSite") }
        onMain {
            assertEquals("the row", isOn, row.createAccessibilityNodeInfo().isChecked)
            assertTrue(row.performClick())
        }
    }

    private fun wants(isPrivate: Boolean) = onMain { services.siteModes.wantsDesktop("http://127.0.0.1/", isPrivate) }

    private fun forget() = onMain {
        services.siteModes.forgetPrivate()
        services.siteModes.choose(isDesktop = false, "127.0.0.1", isPrivate = false)
    }

    @Test fun theSwitchBringsTheOtherPage(): Unit = site().use { site ->
        try {
            val id = opens(site)
            shows(id, "phone", 1, site)
            switches(isOn = false)
            shows(id, "desktop", 2, site)
            shows(opens(site), "desktop", 3, site)
            switches(isOn = true)
            eventually("the phone's page", { "${site.asked.get()}" }) { true.takeIf { site.asked.get() == 4 } }
            assertFalse("the site is forgotten", onMain { "127.0.0.1" in services.siteChoices.contentModes })
        } finally {
            forget()
        }
    }

    /** It loads again by itself, as the version that was chosen. The switch between the two ends is none of the loads that are counted. */
    @Test fun aPageWhoseProcessEndsComesBackInItsVersion(): Unit = site().use { site ->
        fun ends() = onMain { assertTrue(pages(first).filterIsInstance<WebView>().single { it.isShown }.webViewRenderProcess!!.terminate()) }
        try {
            val id = opens(site)
            shows(id, "phone", 1, site)
            switches(isOn = false)
            shows(id, "desktop", 2, site)
            ends()
            eventually("the desktop page once more", { "${site.asked.get()}" }) { true.takeIf { site.asked.get() == 3 } }
            shows(id, "desktop", 3, site)
            switches(isOn = true)
            shows(id, "phone", 4, site)
            ends()
            eventually("the phone's page once more", { "${site.asked.get()}" }) { true.takeIf { site.asked.get() == 5 } }
            shows(id, "phone", 5, site)
        } finally {
            forget()
        }
    }

    @Test fun aPrivateChoiceGoesWithItsSession(): Unit = site().use { site ->
        try {
            first.goPrivate()
            val id = opens(site, isPrivate = true)
            shows(id, "phone", 1, site)
            switches(isOn = false)
            shows(id, "desktop", 2, site)
            assertEquals("private alone", listOf(true, false), listOf(wants(isPrivate = true), wants(isPrivate = false)))
            onMain { for (tab in windows.store.tabs.values.filter { it.isPrivate }.map { it.id }) windows.store.close(tab) }
            eventually("it has gone with the session") { true.takeIf { services.siteModes.wantsDesktop("http://127.0.0.1/", isPrivate = true) == false } }
        } finally {
            forget()
        }
    }
}
