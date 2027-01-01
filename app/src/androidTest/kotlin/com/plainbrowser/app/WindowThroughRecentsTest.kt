package com.plainbrowser.app

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.isPrivateLook
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android ends Plain's process in the background, and the person comes back through Recents. Each test is a process of its own, in this order:
 * `scripts/first-window-phone.sh` starts Plain and lets them join it (`am instrument --no-restart`), as Android would forget the tasks otherwise.
 */
@RunWith(AndroidJUnit4::class)
class WindowThroughRecentsTest {
    private companion object {
        const val HERON = "https://heron.example/"
        /** The script looks for it: this process cannot report its own end. */
        const val LEFT = "all windows are left, and the process ends"
    }

    /** The task and the window of each, one line for each. */
    private val notes get() = File(instrumentation.targetContext.filesDir, "windows")

    @Test fun threeWindowsAreLeft() {
        val apart = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        // The same words as the script's own window: one process has one set of them.
        val store = listOf(TestIsolation.TEST_STORE, "-PlainFieldSheet")
        val ordinary = start("TestEntry", apart, store)
        onMain { ordinary.field.run { setText("heron"); setSelection(1, 3) } }
        ordinary.openSheet()
        ordinary.typeInSheet("egret")
        onMain { ordinary.sheet()!!.moveTo(SheetStop.Large) }
        val private = start("TestEntry", apart, store)
        private.goPrivate()
        onMain { private.field.setText("bittern") }
        private.openSheet()
        private.typeInSheet("spoonbill")
        val aged = start("TestEntry", apart, store)
        onMain { windows.store.open(HERON, window = aged.id) }
        notes.writeText(listOf(ordinary, private, aged).joinToString("\n") { "${it.taskId} ${it.id}" })
        check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        eventually("all have stopped") { true.takeIf { listOf(ordinary, private, aged).none { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } } }
        // Android has their bundles once the main thread is through with the stop.
        instrumentation.waitForIdleSync()
        // Of the third one it was more than four hours ago.
        val memory = LaunchMemory(launchFolder(instrumentation.targetContext))
        val record = checkNotNull(waitFor { memory.read(aged.id) as? LaunchRecord.LastTab }) { "its record was not written" }
        memory.write(aged.id, LaunchRecord.LastTab(record.hint.copy(leftAt = record.hint.leftAt - FixedChoices.freshSearchAfter)))
        note(LEFT)
        // As when Android needs the memory. The end of the run would finish both windows.
        Process.killProcess(Process.myPid())
    }

    /** What a person could see of a window in one of its frames. */
    private data class Seen(val isPrivate: Boolean, val words: List<String>)

    private val seen = ArrayList<Seen>()

    /** Each frame from the first on. */
    private val frames = object : Watch() {
        override fun onActivityCreated(activity: Activity, state: Bundle?) {
            if (activity is BrowserActivity) activity.window.decorView.run {
                viewTreeObserver.addOnPreDrawListener { true.also { seen += Seen(activity.screen.context.isPrivateLook, words(this)) } }
            }
        }
    }

    /** As a tap on the card in Recents: Android starts the task again with what it kept. */
    private fun comeBack(task: Int): BrowserActivity {
        val monitor = instrumentation.addMonitor(BrowserActivity::class.java.name, null, false)
        instrumentation.targetContext.getSystemService(ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == task }.moveToFront()
        val window = checkNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10_000) as BrowserActivity?) { "task $task did not come back" }
        eventually("its first frame") { true.takeIf { window.firstFrame.isDrawn } }
        return window
    }

    /**
     * A start is never private. The script's own window has read the stored tabs by now, so the one that was private is ordinary from its first frame, and none of
     * its frames has a private word. What stands there before the tabs are read is `LaunchOnThePhoneTest`'s (`thenOneThatWasPrivateIsBareCoal`).
     */
    @Test fun allComeBack() {
        val app = instrumentation.targetContext.applicationContext as Application
        app.registerActivityLifecycleCallbacks(frames)
        val (agedTask, agedID) = notes.readLines().last().split(" ")
        val (private, ordinary) = notes.readLines().dropLast(1).map { it.split(" ") }.reversed().map { (task, id) ->
            (comeBack(task.toInt()) to id).also { app.unregisterActivityLifecycleCallbacks(frames) }
        }
        try {
            assertEquals(ordinary.second, "${ordinary.first.id}")
            eventually("the field is open again") { ordinary.first.typed }
            assertEquals(Triple("heron", 1, 3), onMain { ordinary.first.field.run { Triple("$text", selectionStart, selectionEnd) } })
            assertEquals(0, onMain { ordinary.first.field.imeOptions } and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
            assertEquals(private.second, "${private.first.id}")
            assertEquals("", onMain { private.first.typed.orEmpty() })
            onMain {
                assertTrue("its frames were seen", seen.isNotEmpty())
                assertEquals("nothing private in any", emptyList<Seen>(), seen.filter { frame -> frame.isPrivate || frame.words.any { "bittern" in it || "spoonbill" in it } })
            }
            assertNull(onMain { private.first.sheet()?.takeIf { it.isOpen } })
            comeToFront(ordinary.first)
            eventually("the sheet is open again") { true.takeIf { ordinary.first.sheet()?.isOpen == true } }
            assertEquals(SheetStop.Large, onMain { ordinary.first.sheet()!!.stop })
            val aged = comeBack(agedTask.toInt())
            try {
                assertEquals(agedID, "${aged.id}")
                eventually("each window has a launch of its own: the search lies over its page") { true.takeIf { aged.isInField } }
                assertEquals(HERON to "", onMain { windows.store.tabs[windows.store.selectedTabID(aged.id)]?.url to aged.typed })
            } finally { aged.end() }
        } finally {
            onMain { for ((window, _) in listOf(ordinary, private)) window.finishAndRemoveTask() }
        }
    }
}
