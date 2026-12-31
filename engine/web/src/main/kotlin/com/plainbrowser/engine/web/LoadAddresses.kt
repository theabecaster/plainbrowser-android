package com.plainbrowser.engine.web

/**
 * The addresses of the pages that are asked for, load by load, until the engine tells of the end of each. That word comes late: the next load may have asked for its page
 * by then, and nothing of that one may be forgotten, or somebody types a password without being told that it goes in the clear ([PageQuestion.isInClear]). In doubt an
 * address stays. Any thread.
 */
class LoadAddresses {
    private class Load(first: String) {
        val addresses = mutableListOf(first)
        var isRequested = false
    }

    private val loads = mutableListOf<Load>()

    @get:Synchronized val all get() = loads.flatMap { it.addresses }

    /** The app or a link leads to [address], and the request for it goes out next. */
    @Synchronized fun began(address: String) { loads += Load(bare(address)) }

    /** A server sends the last one on. */
    @Synchronized fun sentOn(address: String) {
        val last = loads.lastOrNull() ?: return began(address)
        last.addresses += bare(address)
    }

    /** The first request of a load, also of one that nobody told of: a form, a reload, a step in the list. */
    @Synchronized fun requested(address: String) {
        val load = loads.firstOrNull { !it.isRequested && it.addresses.first() == bare(address) } ?: Load(bare(address)).also { loads += it }
        load.isRequested = true
    }

    /** The load that came to [address] is over, and so is every one before it. Of two at one address it is the older. */
    @Synchronized fun ended(address: String) { loads.subList(0, loads.indexOfFirst { bare(address) in it.addresses } + 1).clear() }

    /** The place in a page is not asked for. */
    private fun bare(address: String) = address.substringBefore('#')
}
