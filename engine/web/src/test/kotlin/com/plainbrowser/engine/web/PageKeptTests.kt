package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ScrollPlace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageKeptTests {
    @Test fun aPlaceIsThreeNumbersAndTheStorageAsItCame() {
        assertEquals(ScrollPlace(0.0, 1200.5, 5000.0), PagePlace.of("[0,1200.5,5000]")!!.scroll)
        assertNull(PagePlace.of("[0,1,2]")!!.storage)
        assertEquals("""[["a,b","1]"]]""", PagePlace.of("""[0,1,2,[["a,b","1]"]]]""")!!.storage)
        for (wrong in listOf("", "null", "[]", "[1,2]", "[1,2,null]", "[1,\"2\",3]", "[1,2,NaN]", "[1,2,Infinity]", "{\"a\":[1,2,3]}")) assertNull(PagePlace.of(wrong), wrong)
    }

    @Test fun onlyOneSiteGetsItBack() {
        assertEquals("https://a.example", PageKept("https://a.example/b?c#d", null, null).origin)
        assertEquals("http://a.example:8080", PageKept("http://a.example:8080/", null, null).origin)
        for (none in listOf("about:blank", "data:text/html,a", "blob:https://a.example/1")) assertNull(PageKept(none, null, null).origin, none)
        fun storageOf(origin: String) = PageKept("https://a.example/b", null, PageStorage(origin, "[]")).script()["storage"]
        assertEquals("[]", storageOf("https://a.example"))
        for (other in listOf("http://a.example", "https://b.example", "https://a.example:444", "null")) assertNull(storageOf(other), other)
    }

    @Test fun nothingOfItIsInAText() {
        val kept = PageKept("https://heron.example/", ScrollPlace(1.0, 2.0, 3.0), PageStorage("https://heron.example", "bittern"))
        assertEquals("PageKept PagePlace", "$kept ${PagePlace.of("[1,2,3,[7]]")}")
    }
}
