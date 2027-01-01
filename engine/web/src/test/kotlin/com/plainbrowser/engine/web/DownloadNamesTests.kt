package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadNamesTests {
    private fun of(disposition: String?, wanted: String? = null, address: String = "https://a/dl/file.bin?x=1#y", type: String? = null) =
        DownloadNames.of(disposition, wanted, address, type) { mapOf("application/pdf" to "pdf", "text/plain" to "txt")[it] }

    /** iOS's `NavigationRulesTests`. */
    @Test fun aNameIsSafeToWrite() {
        assertEquals("_.._etc_passwd", DownloadNames.safe("../../etc/passwd"))
        assertEquals("hidden", DownloadNames.safe("  .hidden "))
        assertEquals("download", DownloadNames.safe(""))
        assertEquals("report.pdf", DownloadNames.safe("report.pdf"))
        assertEquals("a_b_c_d_e", DownloadNames.safe("a\nb\u0000c:d\\e"))
        assertEquals("a_gpj.exe", DownloadNames.safe("a\u202Egpj.exe"), "a mark that turns the rest around")
    }

    @Test fun aLongNameIsCutBetweenLetters() {
        assertEquals("a".repeat(200), DownloadNames.safe("a".repeat(5000)))
        assertEquals("é".repeat(100), DownloadNames.safe("é".repeat(300)))
        assertEquals("a" + "😀".repeat(49), DownloadNames.safe("a" + "😀".repeat(100)))
        assertEquals("download", DownloadNames.safe("a" + "\u0301".repeat(300)), "one letter that is longer than a name")
        assertEquals("a".repeat(196) + ".pdf", DownloadNames.safe("a".repeat(5000) + ".pdf"))
        assertEquals("v2." + "a".repeat(193) + ".pdf", DownloadNames.safe("v2." + "a".repeat(300) + ".pdf"))
        assertEquals("a".repeat(199), DownloadNames.safe("a".repeat(199) + " b".repeat(20)), "no space at its end")
    }

    @Test fun theServersWordIsTheFirst() {
        assertEquals("a b.pdf", of("attachment; filename=\"a b.pdf\"", wanted = "c.pdf"))
        assertEquals("a.pdf", of("attachment; filename=a.pdf; size=3"))
        assertEquals("a\"b;.pdf", of("ATTACHMENT;FILENAME = \"a\\\"b;.pdf\""))
        assertEquals("ñ.pdf", of("attachment; filename=\"n.pdf\"; filename*=UTF-8''%C3%B1.pdf"))
        assertEquals("ñ.pdf", of("attachment; filename*=iso-8859-1'es'%F1.pdf"))
        assertEquals("n.pdf", of("attachment; filename=n.pdf; filename*=utf-8''%F1.pdf"), "no UTF-8")
        assertEquals("a b.pdf", of("attachment; filename=\"a%20b.pdf\""))
        assertEquals("100%.pdf", of("attachment; filename=\"100%.pdf\""))
        assertEquals("one.pdf", of("attachment; filename=one.pdf; filename=two.pdf"))
        assertEquals("one.pdf", of("attachment; filename=one.pdf; filename*=UTF-8''"))
    }

    @Test fun thenThePagesAndThenTheAddress() {
        assertEquals("c.pdf", of("attachment", wanted = "c.pdf"))
        assertEquals("file.bin", of("attachment; filename=\"\""))
        assertEquals("a b.zip", of(null, address = "https://a/x/a%20b.zip/"))
        assertEquals("download", of(null, address = "https://a.com"))
        assertEquals("download", of(null, address = "data:text/html,a/b.html"))
    }

    @Test fun aNameWithoutAnEndingGetsThatOfItsType() {
        assertEquals("ticket.pdf", of(null, address = "https://a/ticket", type = "Application/PDF; charset=x"))
        assertEquals("ticket", of(null, address = "https://a/ticket", type = "application/octet-stream"))
        assertEquals("a.txt", of("attachment; filename=a.txt", type = "application/pdf"))
        assertEquals("Mr. Somebody and others.pdf", of("attachment; filename=\"Mr. Somebody and others\"", type = "application/pdf"))
        for (name in listOf("Mr. Smith", "Report 2026.12")) assertEquals("$name.pdf", of("attachment; filename=\"$name\"", type = "application/pdf"))
        assertEquals("a.7z", of("attachment; filename=a.7z", type = "application/pdf"))
    }

    /** The ending has room in it too. */
    @Test fun noNameIsLongerThanTheLimit() {
        for (name in listOf("a".repeat(200), "a".repeat(197), "é".repeat(100), "a".repeat(9000))) {
            val whole = of(null, wanted = name, type = "application/pdf")
            assertTrue(whole.endsWith(".pdf") && whole.toByteArray().size in 199..200, whole)
        }
    }

    /** It is read on the main thread, and a page writes it. */
    @Test fun aLongAddressIsNotCopied() {
        val long = "x".repeat(5_000_000)
        fun bytes() = (java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).currentThreadAllocatedBytes
        for ((address, name) in listOf("https://a/$long/b.zip" to "b.zip", "https://a/b.zip?$long" to "b.zip", "https://a/b.zip#$long" to "b.zip", "https://a/$long" to "x".repeat(200), "https://$long" to "download", "https://a/b.zip/?q=/c" to "b.zip")) {
            val before = bytes()
            assertEquals(name, of(null, address = address))
            assertTrue(bytes() - before < 2_000_000, "${bytes() - before} bytes")
        }
    }

    @Test fun aFileIsWhatItsServerCallsOne() {
        for (yes in listOf("attachment", " Attachment ; filename=a", "attachment;")) assertTrue(DownloadNames.isAttachment(yes), yes)
        for (no in listOf(null, "", "inline", "inline; filename=attachment", "attachments")) assertFalse(DownloadNames.isAttachment(no), no)
    }

    @Test fun aHeaderWithoutEndCostsNothing() {
        val began = System.nanoTime()
        for (part in listOf("a", "a=", "\"", "\\", "a=\"\\", ";", "%", "%4")) of("attachment; filename=\"" + part.repeat(100_000), wanted = part.repeat(100_000))
        assertTrue(System.nanoTime() - began < 5_000_000_000)
    }
}
