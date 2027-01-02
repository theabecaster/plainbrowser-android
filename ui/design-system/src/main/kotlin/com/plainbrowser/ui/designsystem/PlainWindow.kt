package com.plainbrowser.ui.designsystem

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.WindowValues

/** What a browser window gives to whatever stands in it: its Activity is one (docs/plan/01, 2.2 and 2.3). */
interface PlainWindow {
    val firstFrame: FirstFrame
    /** Where the mode it shows now keeps what no store holds. */
    val values: WindowValues
}

/** The Activity that this context belongs to. */
val Context.activity: Activity?
    get() = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity }

/** The browser window that this context belongs to; null in a window that is none, such as a test's. */
val Context.plainWindow: PlainWindow?
    get() = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? PlainWindow }
