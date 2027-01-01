package com.plainbrowser.testing.support

import com.plainbrowser.core.browsercore.LaunchArguments
import java.net.URLDecoder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TestAddressTests {
    @Test fun theArgumentsAreInTheAddressWhole() {
        val arguments = listOf("-PlainOpen", "a b,c\"d%20;end'é日👧")
        val address = TestAddress.of("com.plainbrowser.app.dev", arguments)
        val value = address.removePrefix("intent:#Intent;component=com.plainbrowser.app.dev/com.plainbrowser.app.TestEntry;S.plain.args=").removeSuffix(";end")
        assertTrue(Regex("[A-Za-z0-9%]+").matches(value)) { address }
        assertEquals(arguments, LaunchArguments.read(URLDecoder.decode(value, "UTF-8")))
    }

    @Test fun aFreshStartSaysSo() =
        assertEquals("intent:#Intent;launchFlags=0x10008000;component=a/com.plainbrowser.app.TestEntry;S.plain.args=x;end", TestAddress.of("a", "x", anew = true))

    @Test fun anotherWindowHasItsOwnEntry() =
        assertEquals("intent:#Intent;component=a/com.plainbrowser.app.PerfReferenceActivity;S.plain.args=x;end", TestAddress.of("a", "x", entry = TestAddress.REFERENCE))

    @Test fun anyTextIsCarried() {
        val value = TestAddress.of("a", "é\" +").substringAfter("S.plain.args=").removeSuffix(";end")
        assertEquals("%C3%A9%22%20%2B", value)
    }
}
