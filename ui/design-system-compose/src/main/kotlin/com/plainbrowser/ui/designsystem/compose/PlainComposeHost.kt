package com.plainbrowser.ui.designsystem.compose

import android.annotation.SuppressLint
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.contentcapture.ContentCaptureManager
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.plainWindow

/**
 * The one place where Compose stands in a window of Plain (docs/plan/01, 2.2 and 2.3).
 *
 * What `rememberSaveable` holds goes to the window's own memory, under [name], and never into Android's saved state: Compose would write a typed text there,
 * a private one too. In private browsing the keyboard does not learn from its fields and AutoFill does not see them.
 *
 * Compose costs more at a start than the launch may take, so a debug build refuses a host before the window has drawn its first frame.
 *
 * @param name tells the hosts of one window apart. The same name finds the same values in an Activity made anew
 * @param of the profile whose things it lists: for those of another one it begins empty
 */
@SuppressLint("ViewConstructor")
class PlainComposeHost(context: Context, private val name: String, private val of: ProfileID? = null, private val content: @Composable () -> Unit) : AbstractComposeView(context) {
    private val window = context.plainWindow.also { if (it != null) refuseBeforeFirstFrame(it.firstFrame) }
    /** Of the mode that this was made for: the window may show the other one by the time this goes. */
    private val values = window?.values
    private var state: HostState? = null
    private var lifecycle: Lifecycle? = null

    init {
        tellNoContentCapture()
        if (context.isPrivateLook) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    private fun newState() = HostState(values, name, of) { lifecycle?.currentState == Lifecycle.State.DESTROYED }

    @Composable override fun Content() = Kept(state) { PlainTheme(content = content) }

    /** Only now: the host of this name before it may have been in the window until a moment ago, and writes as it leaves. */
    override fun onAttachedToWindow() {
        lifecycle = findViewTreeLifecycleOwner()?.lifecycle
        state = newState()
        super.onAttachedToWindow()
    }

    /** It leaves the window, with an Activity that Android makes anew or with a mode: what it holds waits for the next host of this name. */
    override fun onDetachedFromWindow() {
        state?.keep()
        super.onDetachedFromWindow()
    }

    private val hands = mutableListOf<() -> Unit>()

    /** Runs [hand] as the person does something here: a touch, a wheel, a key, or TalkBack's press or scroll. @return ends that */
    internal fun onHand(hand: () -> Unit): () -> Unit {
        hands += hand
        return { hands -= hand }
    }

    private fun acts() = hands.toList().forEach { it() }

    /** With the focus nowhere in it, a key comes by this way alone. */
    private val keys = OnUnhandledKeyEventListener { _, event ->
        if (event.action == KeyEvent.ACTION_DOWN) acts()
        false
    }

    init { addOnUnhandledKeyEventListener(keys) }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) acts()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) acts()
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) acts()
        return super.dispatchKeyEvent(event)
    }

    /** TalkBack presses and scrolls without a touch. */
    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) acts()
        return super.onRequestSendAccessibilityEvent(child, event)
    }

    /** The person is done with it: the next time it begins empty. */
    fun forget() {
        disposeComposition()
        values?.forget(name)
        state = newState()
    }
}

/**
 * Compose tells the phone's content capture what stands in every text, whatever its views say of themselves, and has one switch for the whole process.
 * All of Plain's Compose begins with a host, so it is off before the first composition, and a start without Compose does not pay for it.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun tellNoContentCapture() { ContentCaptureManager.isEnabled = false }

/** Around the content of each window that Compose makes: a dialog and a popup begin with Android's registry again, and with a view of their own. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable private fun Kept(registry: SaveableStateRegistry?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
        if (!isPrivateHere) return@CompositionLocalProvider content()
        val root = LocalView.current
        SideEffect { root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
        InterceptPlatformTextInput(learnsNothing, content)
    }
}

/** One for all: Compose ends the typing under way when it is given another. */
@OptIn(ExperimentalComposeUiApi::class)
private val learnsNothing = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod(object : PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
            request.createInputConnection(outAttributes).also { outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    })
}

/** Compose's dialog, with the values of its content in the window's own memory. `sourceRules` refuses Compose's own. */
@Composable fun PlainDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    val registry = LocalSaveableStateRegistry.current
    val isPrivate = isPrivateHere
    Dialog(onDismissRequest, properties) { PlainTheme(isPrivate) { Kept(registry, content) } }
}

/** The same for a popup. */
@Composable fun PlainPopup(
    place: PopupPositionProvider, onDismissRequest: (() -> Unit)? = null, properties: PopupProperties = PopupProperties(), content: @Composable () -> Unit,
) {
    val registry = LocalSaveableStateRegistry.current
    val isPrivate = isPrivateHere
    Popup(place, onDismissRequest, properties) { PlainTheme(isPrivate) { Kept(registry, content) } }
}
