package com.plainbrowser.app

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.ui.shell.R
import com.plainbrowser.ui.shell.SearchRow

/**
 * What the measured search has in it before anything is typed, in place of the pages a person kept: `search.rows` pages, as the search's own rows. With `search.holdMs` the main
 * thread stands still for that long in the middle of each opening.
 */
internal class SearchStandIn private constructor(private val decor: View, private val hold: Long) : ViewTreeObserver.OnPreDrawListener {
    private var lastInk = 1f

    override fun onPreDraw(): Boolean {
        val ink = decor.findViewById<View>(R.id.searchRows)?.alpha ?: return true
        // Only on its way in: a closing goes through the same places.
        if (ink > lastInk && lastInk < HELD_FROM && ink >= HELD_FROM) SystemClock.sleep(hold)
        lastInk = ink
        return true
    }

    companion object {
        private const val HELD_FROM = 0.3f

        var rows = emptyList<SearchRow>()
            private set

        fun begin(window: Window, start: Intent) {
            rows = List(TestLaunch.extra(start, "search.rows")?.toInt() ?: return) {
                SearchRow.Suggested(AddressBarSuggestion.Page("https://example.com/herons/$it", "A page about herons, number $it", isFavorite = false))
            }
            val hold = TestLaunch.extra(start, "search.holdMs")?.toLong() ?: return
            window.decorView.viewTreeObserver.addOnPreDrawListener(SearchStandIn(window.decorView, hold))
        }
    }
}

internal fun untypedOfBuild(): List<SearchRow> = SearchStandIn.rows
