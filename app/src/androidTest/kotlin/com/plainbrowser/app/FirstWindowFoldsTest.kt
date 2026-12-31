package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.shell.R as Shell
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** When the first window of a process asks for its folds. A process has one first window, and a phone has a hinge or none: one case each (`scripts/folds-emulator.sh`). */
@RunWith(AndroidJUnit4::class)
class FirstWindowFoldsTest {
    private val hasHinge = instrumentation.targetContext.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

    /** The first window, and [draws] at each frame that it draws until it is made. */
    private fun first(draws: (BrowserActivity) -> Unit): BrowserActivity {
        val app = instrumentation.targetContext.applicationContext as Application
        val look = object : Watch() {
            override fun onActivityStarted(activity: Activity) {
                if (activity is BrowserActivity) activity.window.decorView.viewTreeObserver.addOnDrawListener { draws(activity) }
            }
        }
        app.registerActivityLifecycleCallbacks(look)
        return try { launch() } finally { app.unregisterActivityLifecycleCallbacks(look) }
    }

    /** The phone is half open before the process begins. */
    @Test fun itStandsBesideTheFoldFromItsFirstFrame() {
        assumeTrue("no hinge", hasHinge)
        val places = mutableListOf<Rect>()
        var width = 0
        val window = first {
            width = it.window.decorView.width
            it.findViewById<View>(Shell.id.browserFieldRow)?.takeIf { row -> row.isShown && row.width > 0 }?.let { row -> places += Rect().also(row::getGlobalVisibleRect) }
        }
        try {
            eventually("the fold", { windows.memory.folds(window.id) }) { true.takeIf { windows.memory.folds(window.id).singleOrNull()?.isSeparating == true } }
            eventually("a frame") { true.takeIf { places.isNotEmpty() } }
            val drawn = onMain { places.toList() }
            note("${drawn.size} frames: ${drawn.map { "${it.left}..${it.right}" }.distinct()}")
            assertEquals("frames across the fold", 0, drawn.count { it.left < width / 2 && it.right > width / 2 })
        } finally { window.end() }
    }

    /** Every phone would pay for the library otherwise. Whether its classes are loaded cannot be asked: ART loads a class that `findLoadedClass` does not find. */
    @Test fun aPhoneWithoutAHingeAsksAfterItsFirstFrame() {
        assumeTrue("a hinge", !hasHinge)
        val early = mutableListOf<Boolean>()
        val window = first { early += it.folding != null }
        try {
            // The control: it does ask, for a folding phone need not say that it has a hinge.
            eventually("somebody asks") { window.folding }
            assertEquals("asked before the first frame", false, onMain { early.first() })
        } finally { window.end() }
    }
}
