package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * Toasts that wait while a sheet or the switcher is up (BrowserCore/WaitingToasts.swift; docs/state-rules.md, "Toasts"): failures first, then in
 * the order they came. One about the same thing takes the older one's place, and news too old to matter is dropped. A moment is the time since the
 * phone started, its sleep counted.
 */
class WaitingToasts<Element> {
    private class Item<Element>(val element: Element, val id: String?, val isFailure: Boolean, val since: Duration)

    private val items = mutableListOf<Item<Element>>()

    val isEmpty: Boolean get() = items.isEmpty()

    fun add(element: Element, id: String? = null, isFailure: Boolean = false, now: Duration) {
        if (id != null) remove(id)
        items += Item(element, id, isFailure, now)
    }

    fun remove(id: String) {
        items.removeAll { it.id == id }
    }

    fun next(now: Duration): Element? {
        items.removeAll { !it.isFailure && now - it.since > FixedChoices.toastStaleAfter }
        if (items.isEmpty()) return null
        return items.removeAt(items.indexOfFirst { it.isFailure }.coerceAtLeast(0)).element
    }
}
