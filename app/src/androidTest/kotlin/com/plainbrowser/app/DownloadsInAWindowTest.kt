package com.plainbrowser.app

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.Download
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** From a page's link to the list: the toast leads there, and so does More. In a process of its own (`scripts/pages-phone.sh`), so that it is the first download since the start. */
@RunWith(AndroidJUnit4::class)
class DownloadsInAWindowTest : PagesTest(hasFieldSheet = false) {
    private fun downloads() = services.browser().downloads.list.value

    private fun toast(words: String) = waitFor {
        automation.clearCache()
        automation.rootInActiveWindow?.all()?.firstOrNull { "${it.text}" == words || "${it.contentDescription}" == words }
    }

    private val html = "<!doctype html><meta name=viewport content='width=device-width'><title>heron</title><body style='margin:0'><a download=heron.txt href='data:text/plain,heron' style='position:fixed;inset:0'>Save</a>"

    /** The page comes from a server: the engine says a link's name to a document of a site only, and to none that stands in its own address. */
    private fun served(test: (address: String) -> Unit) = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use {
                    val lines = it.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.length}\r\nConnection: close\r\n\r\n$html".toByteArray())
                }
            }.getOrElse { break }
        }
        test("http://127.0.0.1:${server.localPort}/")
    }

    private fun said() = first.screen.run { List(childCount, ::getChildAt) }.filterIsInstance<PaperToastView>().firstOrNull()

    private fun opens(address: String, isPrivate: Boolean): TabID {
        val id = onMain { windows.store.open(url = address, window = first.id, isPrivate = isPrivate) }
        eventually("the page is there") { true.takeIf { first.showsPrivate == isPrivate && windows.store.tabs[id]?.title == "heron" && !tab(id).state.value.isLoading } }
        first.clearForPage()
        eventually("the page is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        return id
    }

    private fun savesItsFile(): Download {
        first.tapPage()
        val file = eventually("the file is there", { downloads() }) { downloads().singleOrNull()?.takeIf { it.state == Download.State.Finished } }
        eventually("the toast", { "${said()?.message} ${said()?.isShown}" }) { true.takeIf { said()?.message == "heron.txt downloaded" && said()?.isShown == true } }
        return file
    }

    @Test fun aFileOfAPageIsToldAndListed() = served { address ->
        val _ = opens(address, isPrivate = false)
        assertEquals("the page's own name for it", "heron.txt", savesItsFile().name)
        check(generateSequence(checkNotNull(toast("Show"))) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Show" }
        eventually("the list") { true.takeIf { first.sheet()?.isOpen == true } }
        pressInSheet("sheetDone")
        eventually("the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.downloads")
        pressInSheet("downloads.clear")
        eventually("the rows are gone") { true.takeIf { downloads().isEmpty() } }
        assertEquals(1, onMain { windows.store.windows.size })
    }

    private fun rows(): List<String> {
        automation.clearCache()
        return automation.rootInActiveWindow?.all()?.mapNotNull { it.viewIdResourceName }?.toList().orEmpty()
    }

    private fun goes() {
        onMain { first.screen.clear { } }
        eventually("the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
    }

    private val isLocked get() = first.findViewById<PrivateCoverView>(Design.id.privateCover)?.run { isShown && isLocked } == true

    /** Not in the list, not in More, and no toast names it. An ordinary window whose list showed it stays in use. */
    @Test fun aPrivateFileIsNotThereWhileTheTabsAreLocked() = served { address ->
        try {
            val private = opens(address, isPrivate = true)
            val file = savesItsFile()
            onMain {
                TestOwner.hasLock = true
                TestOwner.answer = { OwnerCheck.Answer.Cancelled }
                services.privateLock.appLeft()
                assertEquals("in the turn in which it locks", emptyList<Download>(), downloads())
            }
            eventually("its toast has gone") { true.takeIf { isLocked && said()?.isShown != true } }
            val ordinary = opens(address, isPrivate = false)
            first.openSheet()
            eventually("More is there") { true.takeIf { first.sheet()?.isOpen == true } }
            checkNotNull(waitFor { rows().takeIf { "more.newTab" in it } }) { "no More: ${rows()}" }.let { assertFalse("$it", "menu.downloads" in it) }
            goes()

            // Nothing locks as the window leaves private: then the list beside an ordinary page has the file.
            onMain { TestOwner.hasLock = false; check(!services.privateLock.isLocked) }
            assertEquals("open again", listOf(file.id), onMain { downloads().map { it.id } })
            first.openSheet()
            pressInSheet("menu.downloads")
            checkNotNull(waitFor { true.takeIf { "downloads.clear" in rows() } }) { "no list: ${rows()}" }
            onMain {
                TestOwner.hasLock = true
                services.privateLock.appLeft()
                check(services.privateLock.isLocked)
            }
            checkNotNull(waitFor { true.takeIf { rows().isNotEmpty() && "downloads.clear" !in rows() } }) { "the row is there still: ${rows()}" }
            assertFalse("the ordinary window is no private one", onMain { isLocked })
            goes()
            onMain { TestOwner.hasLock = false; check(!services.privateLock.isLocked) }
            onMain { services.browser().downloads.deleteFile(file.id) }
            eventually("the file has gone") { true.takeIf { downloads().isEmpty() } }
            onMain { for (one in listOf(private, ordinary)) windows.store.close(one) }
        } finally { onMain { TestOwner.hasLock = false } }
    }
}
