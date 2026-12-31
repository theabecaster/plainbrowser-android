package com.plainbrowser.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Links started Plain (`scripts/link-router-phone.sh`), and that process has ended. It reads the store that stays, so only that script runs it, on an app it installed. */
@RunWith(AndroidJUnit4::class)
class LinksAfterTheProcessTest {
    @Test fun eachLinkHasOneTabInOrder() = holds(List(5) { "https://heron${it + 1}.example/" })

    /** Those of `ColdLinkTests.aFlood`: five starts, 40 links each, 10 ms apart. */
    @Test fun noLinkOfAFloodIsLost() = holds((1..5).flatMap { round -> List(40) { "https://heron$round-$it.example/" } })

    private fun holds(links: List<String>) {
        val window = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as BrowserActivity
        eventually("the stored tabs") { true.takeIf { windows.isLoaded } }
        val tabs = onMain { windows.store.window(window.id)!!.tabIDs.map { windows.store.tabs.getValue(it).url } }
        window.end()
        val missing = links.filter { it !in tabs }
        note("${missing.size} of ${links.size} links are missing ${missing.map { it.substringAfter("//").substringBefore('.') }}")
        // No assertEquals: its words go to the log of Plain's own user id, and the script looks there for addresses.
        assertTrue("${missing.size} are missing, or they are not in order, once each", tabs == links)
    }
}
