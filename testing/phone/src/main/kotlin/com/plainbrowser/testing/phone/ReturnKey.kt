package com.plainbrowser.testing.phone

import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Return in a text field that a test has just filled by accessibility. That gives the keyboard a new connection to the field, and a key goes through the
 * keyboard: pressed at once, it comes over the old one and Android drops it. Here the field itself gets it, by Android's own action. A test of typing presses the
 * key, as a person does.
 */
object ReturnKey {
    /** @param field the view's whole identifier. @return false while no such field has the focus: ask again */
    fun sendTo(field: String): Boolean =
        InstrumentationRegistry.getInstrumentation().uiAutomation.windows
            .firstNotNullOfOrNull { window -> window.root?.findAccessibilityNodeInfosByViewId(field)?.firstOrNull { it.isFocused } }
            ?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true
}
