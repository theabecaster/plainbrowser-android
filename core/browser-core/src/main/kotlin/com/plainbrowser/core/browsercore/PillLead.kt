package com.plainbrowser.core.browsercore

/**
 * The quiet word that the resting address pill puts before the host ("Not Secure — host"): the one thing about the page that a person most needs to know
 * (BrowserCore/PillLead.swift). At most one shows, so the host keeps its room.
 *
 * Private comes first, because a wrong guess about what Plain keeps costs most. Then Reader, Post View and Translated: what is on screen is not the page as its
 * site sent it. Not Secure is about the connection, and the page sheet says it under any other word.
 */
enum class PillLead(val word: Localized) {
    Private(Localized("Private")),
    Reader(Localized("Reader")),
    PostView(Localized("Post View")),
    Translated(Localized("Translated")),
    NotSecure(Localized("Not Secure"));

    companion object {
        /** Null when the host stands alone. */
        fun resolve(isPrivate: Boolean, isReader: Boolean, isTranslated: Boolean, notSecure: Boolean, isPostView: Boolean = false): PillLead? = when {
            isPrivate -> Private
            // The reader shows the article's text: a translated page under it is not what is on screen.
            isReader -> Reader
            isPostView -> PostView
            isTranslated -> Translated
            notSecure -> NotSecure
            else -> null
        }
    }
}
