package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The pill's one lead word (BrowserCoreTests/PillLeadTests.swift). */
class PillLeadTests {
    private fun lead(private: Boolean = false, reader: Boolean = false, translated: Boolean = false, notSecure: Boolean = false, postView: Boolean = false) =
        PillLead.resolve(private, reader, translated, notSecure, postView)

    @Test fun oneWordByPrecedence() {
        assertEquals(null, lead())
        assertEquals(PillLead.NotSecure, lead(notSecure = true))
        assertEquals(PillLead.Reader, lead(reader = true, notSecure = true))
        assertEquals(PillLead.Translated, lead(translated = true, notSecure = true))
        // The reader shows the article's text, not the translated page under it.
        assertEquals(PillLead.Reader, lead(reader = true, translated = true))
        assertEquals(PillLead.Private, lead(private = true, reader = true, translated = true, notSecure = true))
    }

    /** Swift's tests have no case for it. */
    @Test fun postViewComesAfterReaderAndBeforeTranslated() {
        assertEquals(PillLead.Reader, lead(reader = true, postView = true))
        assertEquals(PillLead.PostView, lead(translated = true, notSecure = true, postView = true))
    }
}
