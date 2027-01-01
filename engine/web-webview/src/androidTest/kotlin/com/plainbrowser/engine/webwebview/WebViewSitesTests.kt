package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.PageRules
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** When the names of sites go before the engine starts: over files as the engine writes them, in a folder that it does not know. */
class WebViewSitesTests {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("sites")
    private val name = "private-0123456789abcdef-3"
    private val whole = """{"profile":{"counter":3,"list":[{"name":"regular.1","path":"Profile 2"},{"name":"$name","path":"Profile 3"}]},"other":{}}"""

    @After fun end() { folder.deleteRecursively() }

    private fun keeps(list: String?, vararg listed: String): Boolean {
        folder.deleteRecursively()
        val sites = listOf("Profile 2", "Profile 3").map { folder.resolve(it).also(File::mkdirs).resolve("Preferences") }
        sites.forEach { it.writeText("a site") }
        if (list != null) folder.resolve("pref_store").writeText(list)
        runBlocking { WebViewProfiles(EngineAccess(isDebug = true), { PageRules.None }) { folder }.forgetSites(if (listed.isEmpty()) null else listed.toSet()) }
        return sites.map { it.exists() }.distinct().single()
    }

    @Test fun onlyAListThatIsWholeAndHasThemAllKeepsTheSites() {
        assertEquals(true, keeps(whole, name))
        assertEquals("without a note", false, keeps(whole))
        assertEquals("another one", false, keeps(whole, name, "private-0123456789abcdef-4"))
        assertEquals("the beginning of a name", false, keeps(whole, name.dropLast(2)))
        assertEquals("no list", false, keeps(null, name))
    }

    /** A name in a part of a list keeps nothing: the list counts only when it can be read to its end and has a folder for the name. */
    @Test fun aListThatTheEngineCannotReadIsNoList() {
        val cuts = (0 until whole.length).filter { keeps(whole.take(it), name) }
        assertEquals(emptyList<Int>(), cuts)
        assertEquals(false, keeps("$whole{", name))
        assertEquals("the name is no profile's", false, keeps("""{"profile":{"list":[]},"other":"$name"}""", name))
        assertEquals("it says no folder", false, keeps("""{"profile":{"list":[{"name":"$name"}]}}""", name))
    }
}
