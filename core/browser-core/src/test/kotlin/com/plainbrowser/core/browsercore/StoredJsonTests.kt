package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StoredJsonTests {
    @Test fun textsComeBack() {
        val texts = listOf("#a", "a \"b\" \\ \n\t\u0000 é 東 \uD83D\uDE00", "")
        assertEquals("""["#a","a \"b\" \\ \u000a\u0009\u0000 é 東 😀",""]""", StoredJson.texts(texts))
        assertEquals(texts, StoredJson.texts(StoredJson.texts(texts)))
        assertEquals(emptyList<String>(), StoredJson.texts("[]"))
    }

    @Test fun anEngineComesBack() {
        val engine = SearchEngine.custom("Wiki \"é\"", "https://wiki.example/?a=1&q=%s")
        assertEquals(engine, StoredJson.engine(StoredJson.engine(engine)))
        // As the iPhone writes it.
        assertEquals(engine, StoredJson.engine("""{"template":"https:\/\/wiki.example\/?a=1&q=%s","name":"Wiki \"é\""}"""))
    }

    @Test fun fieldsComeBack() {
        val fields = linkedMapOf("a" to "x \"y\"\n", "b" to "")
        assertEquals("""{"a":"x \"y\"\u000a","b":""}""", StoredJson.fields(fields + ("c" to null)))
        assertEquals(fields, StoredJson.fields(StoredJson.fields(fields)))
        for (json in listOf("", "{", "[]", "3", "null")) assertNull(StoredJson.fields(json), json)
    }

    @Test fun whatIsDamagedIsNothing() {
        for (json in listOf(null, "", "{", "3", "null", """{"a":"b"}""", "[1]", "[null]")) assertNull(StoredJson.texts(json), json)
        for (json in listOf(null, "", "[]", """{"name":"a"}""", """{"name":1,"template":"https://a.example/%s"}""", """{"name":"a","template":"https://a.example/"}""")) {
            assertNull(StoredJson.engine(json), json)
        }
    }

    @Test fun valuesHaveTheIPhonesTexts() {
        assertEquals(listOf("twelveHours", "oneDay", "oneWeek", "never"), ArchiveAfter.entries.map { it.storedText })
        assertEquals(ArchiveAfter.OneDay, storedValue<ArchiveAfter>("oneDay"))
        assertNull(storedValue<ArchiveAfter>("OneDay"))
        assertNull(storedValue<ArchiveAfter>(null))
    }
}
