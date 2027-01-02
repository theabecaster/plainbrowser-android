package com.plainbrowser.app

import com.plainbrowser.engine.web.Download
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNamesOnAScreenTests {
    private fun file(isPrivate: Boolean) = Download(UUID.randomUUID(), "a.zip", null, isPrivate, Download.State.Finished, 1, 1, null, canDeleteFile = false)

    @Test fun aPrivateFileIsNamedOnAPrivateScreenAlone() {
        val seen = file(isPrivate = false)
        val secret = file(isPrivate = true)
        val list = listOf(seen, secret)
        assertEquals(listOf(true, true, false, true), listOf(seen to false, seen to true, secret to false, secret to true).map { (file, screen) -> list.mayName(file, screen) })
        assertEquals("their rows have gone", listOf(false, false), listOf(seen, secret).map { emptyList<Download>().mayName(it, isPrivateScreen = true) })
    }
}
