package com.plainbrowser.testing.support

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OwnProfileTests {
    @Test fun onlyLinesThatNamePlainCount() {
        assertEquals(listOf(true, true, false, false, false), listOf("1", " 12\n", "0\n", "", "grep: /data/misc/profman/a: No such file or directory").map(OwnProfile::isIn))
        // Not a library's, which every APK has.
        assertEquals("grep -c -F Lcom/plainbrowser/app/PlainApplication; /data/misc/profman/a.b-primary.prof.txt", OwnProfile.question("a.b"))
    }
}
