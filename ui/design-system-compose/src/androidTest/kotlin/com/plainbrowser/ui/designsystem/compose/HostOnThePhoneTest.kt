package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.contentcapture.ContentCaptureManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.PopupPositionProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.ui.designsystem.PlainWindow
import java.lang.reflect.Proxy
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A window as the browser's, with nothing in it. An Activity made anew is the same window. */
class HostWindow : ComponentActivity(), PlainWindow {
    override val firstFrame = FirstFrame()
    override val values = memory.values(id, isPrivate = false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latest = this
    }

    companion object {
        private val memory = WindowMemory()
        var id: WindowID = UUID.randomUUID()
        var latest: HostWindow? = null
    }
}

internal fun inHostWindow(test: (HostWindow) -> Unit) {
    val context = instrumentation.context
    HostWindow.id = UUID.randomUUID()
    val window = instrumentation.startActivitySync(Intent(context, HostWindow::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HostWindow
    try { test(window) } finally { onMain { HostWindow.latest?.finish(); HostWindow.latest = null } }
}

/** As Android makes it after a turn: the next Activity of the same window, which has drawn its first frame. */
internal fun HostWindow.madeAnew(): HostWindow {
    onMain { recreate() }
    eventually("the next Activity", true) { HostWindow.latest !== this }
    return onMain { HostWindow.latest!!.also { it.firstFrame.drawn() } }
}

@RunWith(AndroidJUnit4::class)
class HostOnThePhoneTest {
    private val texts = mutableMapOf<String, MutableState<String>>()

    @Composable private fun Text(name: String) { texts[name] = rememberSaveable { mutableStateOf("") } }

    private object Corner : PopupPositionProvider {
        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
    }

    @Composable private fun Everything() {
        Text("host")
        PlainDialog({ }) { Text("dialog") }
        PlainPopup(Corner) { Text("popup") }
    }

    /** One place in the source for every host, as the app's sheets have: Compose names a value by the place that remembers it. */
    private fun full(context: Context, name: String) = PlainComposeHost(context, name) { Everything() }

    private fun HostWindow.show(names: Set<String>, view: (Context) -> View) {
        texts.clear()
        onMain { setContentView(view(this)) }
        eventually("its content", names) { texts.keys.toSet() }
    }

    private fun saved(window: HostWindow): String = onMain {
        val state = Bundle().also { instrumentation.callActivityOnSaveInstanceState(window, it) }
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(state)
            String(parcel.marshall(), Charsets.ISO_8859_1).replace("\u0000", "")
        } finally { parcel.recycle() }
    }

    @Test fun composeWaitsForTheFirstFrame() = inHostWindow { window ->
        val fault = assertThrows(IllegalStateException::class.java) { onMain { PlainComposeHost(window, "a") { } } }
        assertTrue(fault.message, "first frame" in fault.message!!)
        onMain { window.firstFrame.drawn(); PlainComposeHost(window, "a") { } }
        // A window that is not the browser's has no such rule.
        onMain { PlainComposeHost(instrumentation.context, "a") { } }
    }

    /** Dialogs and popups included, and none of it gets into what Android keeps. */
    @Test fun whatComposeRemembersStaysInTheWindow() = inHostWindow { window ->
        val names = setOf("host", "dialog", "popup")
        onMain { window.firstFrame.drawn() }
        window.show(names) { full(it, "a") }
        onMain { for ((name, text) in texts) text.value = "heron $name" }
        assertFalse("heron" in saved(window))
        window.show(names) { full(it, "a") }
        assertEquals(names.associateWith { "heron $it" }, onMain { texts.mapValues { it.value.value } })
        window.show(names) { full(it, "b") }
        assertEquals(names.associateWith { "" }, onMain { texts.mapValues { it.value.value } })
    }

    /** Compose lets go of all it holds while the Activity ends, before its views leave the window. */
    @Test fun whatComposeRemembersOutlivesTheActivity() = inHostWindow { window ->
        val names = setOf("host", "dialog", "popup")
        onMain { window.firstFrame.drawn() }
        window.show(names) { full(it, "a") }
        onMain { for ((name, text) in texts) text.value = "heron $name" }
        val next = window.madeAnew()
        next.show(names) { full(it, "a") }
        assertEquals(names.associateWith { "heron $it" }, onMain { texts.mapValues { it.value.value } })
        // The control: the same content under another name has nothing.
        next.show(names) { full(it, "b") }
        assertEquals(names.associateWith { "" }, onMain { texts.mapValues { it.value.value } })
    }

    @Test fun whatIsForgottenBeginsEmpty() = inHostWindow { window ->
        val names = setOf("host", "dialog", "popup")
        onMain { window.firstFrame.drawn() }
        lateinit var host: PlainComposeHost
        fun next() = window.show(names) { context -> full(context, "a").also { host = it } }
        next()
        onMain { texts.getValue("host").value = "heron" }
        // The control: only what is forgotten goes.
        next()
        assertEquals("heron", onMain { texts.getValue("host").value })
        onMain { host.forget() }
        next()
        assertEquals("", onMain { texts.getValue("host").value })
    }

    /** The control: Compose by itself hands both to Android, and the search finds them. */
    @Test fun composeAloneTellsAndroid() = inHostWindow { window ->
        window.show(setOf("host", "dialog")) { context ->
            ComposeView(context).apply { id = View.generateViewId(); setContent { Text("host"); Dialog({ }) { Text("dialog") } } }
        }
        onMain { texts.getValue("host").value = "heron"; texts.getValue("dialog").value = "egret" }
        val all = saved(window)
        assertTrue("the host's", "heron" in all)
        // A dialog's own window has a registry of its own, which Android asks as well.
        instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", "Compose alone: a dialog's text is ${if ("egret" in all) "in" else "not in"} the bundle") })
    }

    /** What Compose sends to Android's session is sent to this instead: an interface of Compose's own, which it keeps to itself. */
    private fun listen(host: View, told: MutableList<String>) {
        val view = checkNotNull((host as ViewGroup).getChildAt(0)) { "the host has no Compose view" }
        val manager = view.javaClass.getMethod("getContentCaptureManager\$androidx_compose_ui_ui").invoke(view)!!
        val session = Class.forName("androidx.compose.ui.contentcapture.ContentCaptureSessionWrapper")
        val listener = Proxy.newProxyInstance(session.classLoader, arrayOf(session)) { _, method, arguments ->
            told += "${method.name} ${arguments?.lastOrNull()}"
            if (method.name == "newAutofillId") view.autofillId else null
        }
        manager.javaClass.getMethod("setContentCaptureSession\$androidx_compose_ui_ui", session).invoke(manager, listener)
    }

    /** The control stands last: with Compose's switch on, the next word reaches the session. So the one before it had every chance to. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun composeTellsContentCaptureNothing() = inHostWindow { window ->
        val told = mutableListOf<String>()
        val word = mutableStateOf("")
        var shown = ""
        lateinit var host: View
        onMain { window.firstFrame.drawn() }
        window.show(setOf("host")) { context ->
            PlainComposeHost(context, "a") { Text("host"); BasicText(word.value, onTextLayout = { shown = it.layoutInput.text.text }) }.also { host = it }
        }
        onMain { listen(host, told) }
        try {
            onMain { word.value = "bittern" }
            eventually("the first word", "bittern") { shown }
            instrumentation.waitForIdleSync()
            assertEquals("nothing is told", emptyList<String>(), onMain { told.toList() })
            onMain { ContentCaptureManager.isEnabled = true; word.value = "heron" }
            eventually("the control", true) { told.any { "heron" in it } }
            assertFalse(onMain { told.any { "bittern" in it } })
        } finally { onMain { ContentCaptureManager.isEnabled = false } }
    }
}
