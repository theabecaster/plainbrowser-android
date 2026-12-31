package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageTitleTests {
    @Test fun anAddressInPlaceOfATitleIsNone() {
        for ((title, address) in listOf(
            "a.example" to "http://a.example/", "a.example:81/b c" to "http://a.example:81/b%20c", "https://a.example" to "https://a.example/",
            "https://a.example/b?c#d" to "https://me:word@a.example/b?c#d", "https://b\u00fccher.example/x" to "https://xn--bcher-kva.example/x",
        )) assertEquals("", PageTitle.of(title, address), address)
    }

    @Test fun aTitleStays() {
        for ((title, address) in listOf("A" to "http://a.example/A", "a.example" to "https://a.example/", "" to "", "" to "http://a.example/", "x" to ""))
            assertEquals(title, PageTitle.of(title, address), address)
    }
}
