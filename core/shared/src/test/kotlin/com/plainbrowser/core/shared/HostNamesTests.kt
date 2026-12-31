package com.plainbrowser.core.shared

import com.plainbrowser.core.browsercore.Idna
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The names of hosts in the app's links: `Idna` of `:core:browser-core` behind the seam, against the iPhone's recorded answers. */
class HostNamesTests {
    @Test fun everyRecordedHostHasTheIPhonesName() {
        val names = HostNames(Idna::toAscii)
        val file = StrictJson(checkNotNull(javaClass.getResource("/plain-link-answers.json")).readText()).read() as Map<*, *>
        val hosts = file["hosts"] as Map<*, *>
        assertEquals(348, hosts.size)
        assertEquals(emptyList<String>(), hosts.filter { (host, name) -> names.toASCII(host as String) != name }.map { (host, name) -> "$host: $name, not ${names.toASCII(host as String)}" })
    }
}
