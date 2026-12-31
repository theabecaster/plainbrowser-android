package com.plainbrowser.app

import android.content.Intent
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Links of the web that an app owns (docs/plan/02, WE-041), with Android's part in it. The app is the tests' own package: Android is told that the hosts are its. */
@RunWith(AndroidJUnit4::class)
class AppLinksOnThePhoneTest : PagesTest() {
    /** One for each test: a host whose app has just had a link stays in Plain for a while. */
    private companion object { val HOSTS = listOf("sent.example", "tapped.example", "behind.example", "gone.example", "two.example") }

    private val owner get() = instrumentation.context.packageName
    /** As a person says it in the settings of an app. */
    private fun owns(isIts: Boolean) {
        shell("pm set-app-links-user-selection --user cur --package $owner $isIts ${HOSTS.joinToString(" ")}")
        val said = shell("pm get-app-links --user cur $owner")
        assertEquals("Android took it: $said", isIts, HOSTS.all { it in said.substringAfter("Enabled:", "").substringBefore("Disabled:") })
    }

    @Before fun own() = owns(true)

    @After fun disown() {
        shell("input keyevent KEYCODE_HOME")
        owns(false)
    }

    private fun front(): String? = (automation.rootInActiveWindow as AccessibilityNodeInfo?)?.packageName?.toString()
    private fun count() = onMain { windows.store.tabs.size }
    /** Not on the main thread: the window that is asked may be ours. */
    private fun comes(what: String, isIt: (String) -> Boolean) = checkNotNull(waitFor { front()?.takeIf(isIt) }) { "$what did not come: ${front()}" }
    private fun ownerComes() = comes("the app") { it == owner }
    private fun send(address: String) = onMain {
        val context = instrumentation.targetContext
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address), context, RouterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** All of it is one link. */
    private fun page(link: String) =
        "data:text/html;base64," + Base64.getEncoder().encodeToString("<!doctype html><meta name=viewport content='width=device-width'><title>ready</title><a href='$link' style='position:fixed;inset:0'>go</a>".toByteArray())

    private fun opens(address: String): TabID {
        val id = onMain { windows.store.open(url = address, window = first.id) }
        eventually("the page") { true.takeIf { windows.store.tabs[id]?.title == "ready" } }
        return id
    }

    @Test fun aLinkSentToPlainOpensItsApp() {
        val before = count()
        send("https://sent.example/1")
        ownerComes()
        assertEquals("no tab was made", before, count())
    }

    @Test fun aTappedLinkOpensItsAppAndThePageStays() {
        val link = page("https://tapped.example/2")
        val id = opens(link)
        val before = count()
        first.tapPage()
        ownerComes()
        assertEquals(before, count())
        assertEquals("ready", onMain { windows.store.tabs[id]!!.title })
        assertFalse(onMain { tab(id).state.value.isLoading })
    }

    /** Also for an app that is gone since: the question and the start are one call. */
    @Test fun withoutAnOwnerItStaysInPlain() {
        owns(false)
        send("https://gone.example/3")
        val id = eventually("its tab") { windows.store.selectedTabID(first.id)?.takeIf { windows.store.tabs[it]?.url == "https://gone.example/3" } }
        assertFalse("nobody else came", front() == owner)
        assertEquals("https://gone.example/3", onMain { windows.store.tabs[id]!!.url })
    }

    /** Two entries of an app take this link. Android asks nobody: of all that may have it, it takes one. */
    @Test fun ofTwoAndroidTakesOne() {
        val before = count()
        send("https://two.example/1")
        ownerComes()
        assertEquals(before, count())
    }

    /** The hosts that shorten links: Plain gets theirs, and the app the one behind it. */
    @Test fun aLinkThatLeadsToAnAppLeavesNoTab() = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use {
                    val lines = it.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: https://behind.example/4\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            }.getOrElse { break }
        }
        val stays = opens(page("https://a.example/"))
        val before = count()
        send("http://127.0.0.1:${server.localPort}/")
        ownerComes()
        eventually("its tab goes") { true.takeIf { windows.store.tabs.size == before } }
        assertTrue("the one before is in front", onMain { windows.store.selectedTabID(first.id) == stays })
    }
}
