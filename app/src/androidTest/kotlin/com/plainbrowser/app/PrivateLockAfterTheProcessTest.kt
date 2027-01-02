package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.TestIsolation
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The process ends while the private tabs are locked: they live in memory alone, so nothing of them is left. Each test is a process of its own, in this order, and
 * `am force-stop` comes between them: `scripts/pages-phone.sh` runs them.
 */
@RunWith(AndroidJUnit4::class)
class PrivateLockAfterTheProcessTest {
    private val regular = "about:blank#heron"
    private val secret = "about:blank#bittern"
    private fun filesWith(text: String): List<File> = checkNotNull(TestIsolation.directory).walkTopDown().filter { it.isFile && text in it.readBytes().toString(Charsets.ISO_8859_1) }.toList()

    @Test fun lockedTabsAreLeft() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, TestIsolation.RESET))
        eventually("the store is read") { true.takeIf { windows.isLoaded } }
        onMain {
            TestOwner.answer = { OwnerCheck.Answer.Cancelled }
            TestOwner.hasLock = true
            windows.store.open(regular, window = window.id)
            windows.store.open(secret, window = window.id, isPrivate = true)
        }
        eventually("the private screen") { true.takeIf { window.showsPrivate } }
        onMain { window.moveTaskToBack(true) }
        eventually("locked") { true.takeIf { (window.application as PlainApplication).services.privateLock.isLocked } }
        assertNotNull("the ordinary tab is written", waitFor { true.takeIf { filesWith(regular).isNotEmpty() } })
        assertEquals("the private one is not", emptyList<File>(), filesWith(secret))
    }

    @Test fun nothingOfThemComesBack() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE))
        eventually("the ordinary tab is read") { true.takeIf { windows.isLoaded && windows.store.tabs.values.any { it.url == regular } } }
        onMain {
            assertFalse(window.showsPrivate)
            assertEquals(0, windows.store.tabs.values.count { it.isPrivate })
            assertFalse((window.application as PlainApplication).services.privateLock.isLocked)
            assertEquals("nobody is asked", 0, TestOwner.asked)
        }
        assertTrue("${filesWith(secret)}", filesWith(secret).isEmpty())
        window.end()
    }
}
