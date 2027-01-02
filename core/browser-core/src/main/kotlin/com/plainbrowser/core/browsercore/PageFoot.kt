package com.plainbrowser.core.browsercore

/** What a page has fixed at its lower edge. */
enum class PageFoot {
    None,

    /** It leaves the covered part empty. */
    Clear,

    /** It stands there now, and the page says that it makes room for what covers it (`viewport-fit=cover`). */
    Lifts,
    Stands,
}
