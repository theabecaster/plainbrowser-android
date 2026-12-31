package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.RectF
import android.widget.TextView
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetStop
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/**
 * A sheet that says what it was given and does what a test taps.
 *
 * @param isThere null: the shell's own rule
 * @param high in dp
 * @param builds the rows of Site Settings that this build can do
 */
internal class FakeMore(
    private val isThere: Boolean? = true, private val high: Int = 200, private val label: LargeLabelled? = null, private val builds: Set<SiteSettingsItem> = emptySet(),
) : MoreSheet {
    lateinit var model: StateFlow<PageSheetModel>
    lateinit var actions: PageSheetActions

    override val stops = listOf(SheetStop.Medium, SheetStop.Large)
    override fun has(item: SiteSettingsItem) = item in builds
    override fun isThere(model: PageSheetModel) = isThere ?: super.isThere(model)
    override fun content(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions): SheetContent {
        this.model = model
        this.actions = actions
        return object : SheetContent {
            override val view = TextView(context).apply { text = "sheet"; minHeight = (high * resources.displayMetrics.density).roundToInt() }
            override fun setFoot(pixels: Int) = Unit
            override fun labelled(x: Float, y: Float) = label
            /** The whole of it is the row. */
            override fun place(id: String, into: RectF): Boolean {
                val at = IntArray(2).also(view::getLocationInWindow)
                into.set(at[0].toFloat(), at[1].toFloat(), at[0] + view.width.toFloat(), at[1] + 48 * view.resources.displayMetrics.density)
                return id == PageSheetItem.SiteSettings.id
            }
        }
    }
}
