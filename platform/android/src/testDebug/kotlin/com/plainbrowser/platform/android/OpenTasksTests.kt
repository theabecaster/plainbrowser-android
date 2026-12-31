package com.plainbrowser.platform.android

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenTasksTests {
    @Test fun onlyAWholeAddressNamesAWindow() {
        val id = UUID.randomUUID()
        assertEquals(id, windowNamed("plain-window:$id"))
        for (address in listOf(null, "", "$id", "plain-window:", "plain-window:heron", "https://heron.example/$id", "xplain-window:$id")) assertEquals(address, "none", runCatching { windowNamed(address) ?: "none" }.getOrElse { "$it" })
    }
}
