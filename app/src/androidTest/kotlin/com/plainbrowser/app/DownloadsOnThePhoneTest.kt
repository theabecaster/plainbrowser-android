package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.Download
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Files in the whole app, with the real engine and the app's own list of them. The rules are [com.plainbrowser.engine.web.Downloads]' own cases. */
@RunWith(AndroidJUnit4::class)
class DownloadsOnThePhoneTest : PagesTest() {
    private val downloads get() = services.browser().downloads
    private val pictures get() = services.browser().pictures

    /** A page with a link to a file, at a server on this phone. */
    private fun serving(work: (site: String) -> Unit) = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use {
                    val lines = it.getInputStream().bufferedReader()
                    val isFile = lines.readLine().orEmpty().startsWith("GET /file")
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    val (head, body) = if (isFile) "application/zip\r\nContent-Disposition: attachment; filename=\"a b.zip\"" to BYTES else "text/html" to PAGE
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: $head\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }.getOrElse { if (server.isClosed) break }
        }
        work("http://127.0.0.1:${server.localPort}")
    }

    /** A tab at the page, and then its file. */
    private fun saves(site: String, isPrivate: Boolean = false): TabID {
        val id = onMain { windows.store.open(url = "$site/", window = first.id, isPrivate = isPrivate) }
        eventually("the page is there") { true.takeIf { tab(id).state.value.run { title == "two" && !isLoading } } }
        first.clearForPage()
        eventually("the page is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        onMain { tab(id).load("$site/file") }
        val saved = eventually("its file", { "${downloads.list.value}" }) { of(id)?.takeIf { it.state == Download.State.Finished } }
        assertEquals(listOf("a b.zip", isPrivate), listOf(saved.name, saved.isPrivate))
        assertEquals(BYTES, TestIsolation.folder("Downloads")!!.resolve("${saved.file!!.number}").listFiles()!!.single().readText())
        return id
    }

    private fun of(id: TabID) = downloads.list.value.singleOrNull { it.tab == id }

    /** The page stays where it was, and leaves with its picture. A tab that closes takes its picture along and leaves the row. */
    @Test fun aFileIsSavedAndItsPageStays() = serving { site ->
        val id = saves(site)
        eventually("the page again", { "${tab(id).state.value}" }) { true.takeIf { tab(id).state.value.run { address == "$site/" && title == "two" && !isLoading && failure == null } } }
        onMain { windows.store.open(url = page("ibis"), window = first.id) }
        val _ = eventually("its picture") { pictures.cached(id) }
        onMain { windows.store.close(id) }
        eventually("no picture") { true.takeIf { pictures.cached(id) == null } }
        assertEquals(Download.State.Finished, onMain { of(id)?.state })
    }

    /** The row of a private file goes with the last private tab, and that of another one stays. */
    @Test fun aPrivateFilesRowEndsWithTheSession() = serving { site ->
        val other = saves(site)
        val id = saves(site, isPrivate = true)
        // Other cases of this process may have left private tabs, and the session lasts as long as any.
        onMain { for (window in windows.store.windows) windows.store.closeAllTabs(window.id, isPrivate = true) }
        assertEquals("private tabs", 0, onMain { windows.store.tabs.values.count { it.isPrivate } })
        eventually("its row is gone", { "${downloads.list.value}" }) { true.takeIf { of(id) == null } }
        onMain {
            assertNotNull(of(other))
            assertNull(pictures.cached(id))
        }
    }

    /** The one that runs at Clear History and Data goes on without its page's view, and keeps its row. */
    @Test fun aClearLeavesTheOneThatRuns() {
        val goesOn = CountDownLatch(1)
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) runCatching {
                    val client = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            client.use {
                                val lines = it.getInputStream().bufferedReader()
                                val isFile = lines.readLine().orEmpty().startsWith("GET /file")
                                while (!lines.readLine().isNullOrEmpty()) Unit
                                val out = it.getOutputStream()
                                fun head(kind: String, length: Int) = "HTTP/1.1 200 OK\r\nContent-Type: $kind\r\nContent-Length: $length\r\nConnection: close\r\n\r\n"
                                if (!isFile) return@use out.write((head("text/html", PAGE.length) + PAGE).toByteArray())
                                out.write((head("application/zip\r\nContent-Disposition: attachment; filename=\"a b.zip\"", BYTES.length) + BYTES.take(5)).toByteArray())
                                out.flush()
                                goesOn.await()
                                out.write(BYTES.drop(5).toByteArray())
                            }
                        }
                    }
                }
            }
            val site = "http://127.0.0.1:${server.localPort}"
            val id = onMain { windows.store.open(url = "$site/", window = first.id) }
            eventually("the page is there") { true.takeIf { tab(id).state.value.run { title == "two" && !isLoading } } }
            onMain { tab(id).load("$site/file") }
            val _ = eventually("it runs") { of(id)?.takeIf { it.state == Download.State.Running } }
            val before = services.clearing.state.value.count
            onMain { services.clearing.start(this) }
            eventually("the clear is done") { true.takeIf { services.clearing.state.value.run { count == before + 1 && !isClearing } } }
            assertFalse("it failed", services.clearing.state.value.hasFailed)
            assertEquals(Download.State.Running, onMain { of(id)?.state })
            goesOn.countDown()
            val saved = eventually("its file", { "${downloads.list.value}" }) { of(id)?.takeIf { it.state == Download.State.Finished } }
            assertEquals(BYTES, TestIsolation.folder("Downloads")!!.resolve("${saved.file!!.number}").listFiles()!!.single().readText())
        }
    }

    private companion object {
        /** Two colours: the word that the file is there lies over the page as it leaves, so the page draws itself, and of nearly one colour that is no picture. */
        const val PAGE = "<!doctype html><title>two</title><body style='background:linear-gradient(#355 50%,#a63 50%) fixed'><a href=/file>Go</a>"
        const val BYTES = "the bytes of the file"
    }
}
