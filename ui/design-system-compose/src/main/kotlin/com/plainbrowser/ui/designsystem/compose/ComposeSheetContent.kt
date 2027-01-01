package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.unit.Dp
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.ui.designsystem.SheetContent

/**
 * What stands in a sheet, in Compose. Only the content is: the sheet and all that a finger drags are Views. A list in it hands the finger on to the sheet
 * at its top.
 *
 * @param name the sheet's own, under which the window keeps what its content remembers ([PlainComposeHost])
 * @param of the profile whose things it lists
 * @param content gets the foot that it keeps free under its last row: a list as its content padding, anything else as padding
 */
class ComposeSheetContent(context: Context, name: String, of: ProfileID? = null, content: @Composable (foot: Dp) -> Unit) : SheetContent {
    private var kept by mutableIntStateOf(0)
    /** For content that closes its rows up in a popover with too little room. */
    var isPopover by mutableStateOf(false)
        private set

    private val compose = PlainComposeHost(context, name, of) {
        Box(Modifier.nestedScroll(rememberNestedScrollInteropConnection())) { content(with(LocalDensity.current) { kept.toDp() }) }
    }

    override val view: View get() = compose

    override fun setFoot(pixels: Int) { kept = pixels }
    override fun setInPopover(isIt: Boolean) { isPopover = isIt }

    /**
     * The view stays in the window, out of sight, so Compose would keep its effects running. The next layout composes it anew.
     *
     * A sheet also says so when its whole window goes, and then its content has left the window before it: nobody closed it, and it comes back as it was.
     */
    override fun gone() { if (compose.isAttachedToWindow) compose.forget() }
}
