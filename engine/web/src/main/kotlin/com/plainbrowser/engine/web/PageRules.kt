package com.plainbrowser.engine.web

/** What says of an address that its page does not open (docs/plan/02, 2.4). The blocker is the first, in step 7.8. Any thread. */
interface PageRules {
    /** While it is false nothing is asked, and no load waits for a thread. */
    val hasAny: Boolean

    fun stops(address: String): Boolean

    object None : PageRules {
        override val hasAny get() = false
        override fun stops(address: String) = false
    }
}
