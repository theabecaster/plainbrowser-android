package com.plainbrowser.ui.shell

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.view.Choreographer
import android.view.ContextThemeWrapper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.ControlVisibility.Dimmed
import com.plainbrowser.core.browsercore.ControlVisibility.Hidden
import com.plainbrowser.core.browsercore.ControlVisibility.Shown
import com.plainbrowser.core.browsercore.PageAppearanceIndicator
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.PillReloadFace
import com.plainbrowser.ui.designsystem.R as Theme
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

// What the bar's tests on a phone share. They touch no setting: another look, size of text or language is a context's own.

internal val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()

internal fun <T> onMain(work: () -> T): T {
    var result: Result<T>? = null
    instrumentation.runOnMainSync { result = runCatching(work) }
    return result!!.getOrThrow()
}

/** A window of the app; gone afterwards. */
internal fun inWindow(test: (ComponentActivity) -> Unit) {
    val activity = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as ComponentActivity
    try { test(activity) } finally { onMain { activity.finish() } }
}

/** Waits until [value] is [expected], and looks again after each frame. */
internal fun <T> eventually(what: String, expected: T, value: () -> T) {
    val end = System.nanoTime() + 10_000_000_000
    var last = onMain(value)
    while (last != expected) {
        if (System.nanoTime() > end) return fail("$what: expected $expected, it is $last")
        frames(1)
        last = onMain(value)
    }
}

/** Lets this many frames of the display go by. */
internal fun frames(count: Int) = repeat(count) {
    val drawn = CountDownLatch(1)
    onMain { Choreographer.getInstance().postFrameCallback { drawn.countDown() } }
    drawn.await(1, TimeUnit.SECONDS)
}

/** Calls [look] on the main thread in each frame of the display, with the frame's time, until the answer is called. */
internal fun eachFrame(look: (Long) -> Unit): () -> Unit {
    var isOver = false
    val next = object : Choreographer.FrameCallback {
        override fun doFrame(time: Long) {
            if (isOver) return
            look(time)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }
    onMain { Choreographer.getInstance().postFrameCallback(next) }
    return { onMain { isOver = true } }
}

internal fun Context.looking(isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en", density: Float = 1f): Context {
    val own = Configuration(resources.configuration).apply {
        this.fontScale = fontScale
        densityDpi = (densityDpi * density).toInt()
        uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or (if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        setLocales(LocaleList(Locale.forLanguageTag(language)))
    }
    // The window stays within reach: a dialog needs it.
    return ContextThemeWrapper(this, Theme.style.Theme_Plain).apply { applyOverrideConfiguration(own) }.withPrivateLook(isPrivate)
}

/** What the display was given of this window. */
internal fun ComponentActivity.picture(): Bitmap {
    val picture = onMain { Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888) }
    val result = AtomicInteger(-1)
    val copied = CountDownLatch(1)
    PixelCopy.request(window, picture, { result.set(it); copied.countDown() }, Handler(Looper.getMainLooper()))
    assertTrue(copied.await(5, TimeUnit.SECONDS))
    assertEquals(PixelCopy.SUCCESS, result.get())
    return picture
}

internal fun Bitmap.keep(name: String) {
    val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "bar").apply { mkdirs() }
    File(folder, "$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}

internal val start = PhoneBarModel()

internal fun onPage(
    host: String = "developer.apple.com", canGoBack: Boolean = true, canGoForward: Boolean = false, hasMessages: Boolean = false, isLoading: Boolean = false,
    page: PillPage = PillPage("https://$host/"), hasGrabber: Boolean = false,
    appearance: PageAppearanceIndicator = PageAppearanceIndicator.Hidden, isAppearanceOwn: Boolean = false,
) = PhoneBarModel(
    back = if (canGoBack) Shown else Dimmed, forward = if (canGoForward) Shown else Hidden, messages = if (hasMessages) Shown else Hidden, isBesidePill = false,
    pill = PillModel(page, if (isLoading) PillReloadFace.Stop else PillReloadFace.Reload, hasGrabber, isLoading, "3 tabs", appearance, isAppearanceOwn),
)
