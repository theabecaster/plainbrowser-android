package com.plainbrowser.app

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.StrictMode
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.core.storage.DownloadEntry
import com.plainbrowser.engine.web.Download
import com.plainbrowser.engine.web.DownloadEvents
import com.plainbrowser.engine.web.DownloadHead
import com.plainbrowser.engine.web.DownloadSource
import com.plainbrowser.engine.web.DownloadStore
import com.plainbrowser.engine.web.DownloadWish
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.UnseenWork
import com.plainbrowser.platform.android.SavedDownloads
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import java.io.File
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What another app gets of a file in the phone's own Downloads: this file, to read, and nothing else. Only on an emulator: the folder is the phone's. */
@RunWith(AndroidJUnit4::class)
class FilesForOtherAppsTest : PagesTest(hasFieldSheet = false) {
    private val context get() = instrumentation.targetContext
    private val place by lazy { SavedDownloads(context) { null } }
    private val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private val taken = LinkedBlockingQueue<Intent>()
    private val listener = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { taken += intent } }
    private val made = mutableListOf<Long>()

    private val downloads by lazy {
        val store = object : DownloadStore {
            override suspend fun entries() = emptyList<DownloadEntry>()
            override suspend fun save(entry: DownloadEntry) = Unit
            override suspend fun delete(ids: Collection<UUID>) = Unit
            override suspend fun clear() = Unit
        }
        val source = DownloadSource { wish ->
            object : DownloadSource.Bringing {
                override fun close() = Unit
                override suspend fun bring(into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
                    begun(DownloadHead(null, 5) { wish.name!! })
                    into.writeText("heron")
                }
            }
        }
        val events = object : DownloadEvents {
            override fun started(download: Download) = Unit
            override fun ended(download: Download) = Unit
        }
        val work = object : UnseenWork {
            override fun begins(work: Any) = Unit
            override fun ends(work: Any) = Unit
        }
        Downloads(scope, store, place, source, { context.cacheDir.resolve("files-for-others") }, work, events, { true })
    }
    private val ways by lazy { first.filesOf(downloads) {} }

    @Before fun listens() { val _ = context.registerReceiver(listener, IntentFilter("com.plainbrowser.TAKEN"), Context.RECEIVER_EXPORTED) }
    @After fun clears() {
        context.unregisterReceiver(listener)
        scope.cancel()
        for (number in made) { val _ = context.contentResolver.delete(place.address(number), null, null) }
        val _ = context.cacheDir.resolve("files-for-others").deleteRecursively()
    }

    private fun file(name: String, isPrivate: Boolean = false): Download {
        onMain { downloads.start(DownloadWish("https://a.example/$name", ClientGroup.Profile("one"), WebSource(null, "agent") { _, _ -> null }, name), null, isPrivate) }
        val row = eventually("$name is there", { downloads.list.value }) { downloads.list.value.find { it.state == Download.State.Finished && it.file?.number !in made } }
        made += row.file!!.number
        return row
    }

    /** In front, for Android starts nothing from elsewhere. */
    private fun leads(way: suspend FilesOfDownloads.() -> Unit) {
        eventually("the window is in front") { true.takeIf { first.hasWindowFocus() } }
        onMain { val _ = scope.launch { ways.way() } }
    }

    private fun getsOnly(row: Download) {
        val got = checkNotNull(taken.poll(15, TimeUnit.SECONDS)) { "no app got it: ${fronts()}" }
        assertEquals(listOf(row.file!!.number, "heron", false, ""), listOf(got.getLongExtra("number", 0), got.getStringExtra("text"), got.getBooleanExtra("writes", true), got.getStringExtra("others")))
    }

    /** The apps whose windows are on the screen. */
    private fun fronts() = roots().mapNotNull { it.packageName?.toString() }.toSet()

    @Test fun anAppMayReadTheOneFile() {
        val _ = file("before.epub")
        val row = file("heron.epub")
        val _ = file("after.epub")
        leads { assertTrue(open(row.id)) }
        getsOnly(row)
        leads { share(row.id) }
        val word = checkNotNull(waitFor { roots().flatMap { root -> root.nodes() }.firstOrNull { "${it.text}" == "Taker" } }) { "the sheet has no Taker: ${fronts()}" }
        assertTrue(generateSequence(word) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        getsOnly(row)
    }

    private fun AccessibilityNodeInfo.nodes(): List<AccessibilityNodeInfo> = listOf(this) + (0 until childCount).mapNotNull(::getChild).flatMap { it.nodes() }

    @Test fun aFileThatIsAnotherOneByNowGoesToNobody() {
        val row = file("heron.epub")
        assertEquals(1, context.contentResolver.update(place.address(row.file!!.number), ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "crane.epub") }, null, null))
        leads { assertTrue("that is no fault of the apps", open(row.id)) }
        eventually("the row has gone") { true.takeIf { downloads.list.value.isEmpty() } }
        assertEquals(null, taken.poll(1, TimeUnit.SECONDS))
    }

    /** An ordinary file of a private window, tapped as the window leaves: the phone is asked for it first, and the answer comes behind the locked screen. */
    @Test fun whatWasChosenBeforeTheLockOpensNothingOverIt() {
        val row = file("heron.epub")
        val tab = first.open("plover", isPrivate = true)
        try {
            eventually("the window is in front") { true.takeIf { first.hasWindowFocus() } }
            val ends = onMain {
                TestOwner.hasLock = true
                TestOwner.answer = { OwnerCheck.Answer.Cancelled }
                val chosen = listOf<suspend FilesOfDownloads.() -> Unit>({ assertTrue("that is no fault of the apps", open(row.id)) }, { share(row.id) })
                chosen.map { way -> scope.launch { ways.way() } }.also { all ->
                    assertTrue("the phone is still being asked", all.all(Job::isActive))
                    services.privateLock.appLeft()
                }
            }
            eventually("both have ended") { true.takeIf { ends.all(Job::isCompleted) } }
            eventually("the locked screen") { first.findViewById<PrivateCoverView>(Design.id.privateCover)?.takeIf { it.isShown && it.isLocked } }
            assertEquals("no app got it", null, taken.poll(2, TimeUnit.SECONDS))
            assertTrue("nothing stands over it: ${fronts()}", onMain { first.hasWindowFocus() })
        } finally {
            onMain {
                TestOwner.hasLock = false
                windows.store.close(tab)
            }
        }
    }

    /** Recents may show the window again when the list has gone, and not with the row: that is still drawn for a moment. */
    @Test fun aListThatShowedAPrivateFileStaysOutOfRecents() {
        val told = mutableListOf<Boolean>()
        val row = file("heron.epub", isPrivate = true)
        val screen = onMain { scope.launch { ListOfDownloads(downloads) { told += it }.lines.collect {} } }
        eventually("the row is seen") { told.lastOrNull()?.takeIf { it } }
        onMain { downloads.privateTabsAreLocked = true }
        eventually("the row has gone") { true.takeIf { downloads.list.value.none { it.id == row.id } } }
        assertEquals(setOf(true), onMain { told.toSet() })
        onMain { screen.cancel() }
        eventually("the list has gone") { true.takeIf { !told.last() } }
    }

    /** What Android shows for an app's file is noted for docs/decisions.md, for it is Android's to change. */
    @Test fun aTapOnAnAppShowsTheFolder() {
        val row = file("heron.apk")
        assertEquals("application/vnd.android.package-archive", row.type)
        eventually("the window is in front") { true.takeIf { first.hasWindowFocus() } }
        onMain {
            val guards = StrictMode.allowThreadDiskReads()
            try { first.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(place.address(row.file!!.number), row.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } finally { StrictMode.setThreadPolicy(guards) }
        }
        val seen = LinkedHashSet<String>()
        // To its end: nothing tells of a window that does not come.
        val _ = waitFor<Unit> {
            seen += "${fronts()} ${onMain { first.hasWindowFocus() }}"
            null
        }
        note("Android's own answer to a tap on an app, with whether our window has the focus: $seen")
        if (onMain { !first.hasWindowFocus() }) { val _ = shell("input keyevent KEYCODE_BACK") }
        leads { assertTrue(open(row.id)) }
        val files = checkNotNull(waitFor { fronts().firstOrNull { "documentsui" in it } }) { "no Files: ${fronts()}" }
        note("the tap shows $files")
        val _ = shell("am force-stop $files")
    }
}
