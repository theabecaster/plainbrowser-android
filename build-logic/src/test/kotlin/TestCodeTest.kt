import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TestCodeTest {
    private val classes = setOf("com.a.Probes", "com.a.ProbesKt")
    private fun traces(text: String, charset: java.nio.charset.Charset = Charsets.UTF_8) = testTraces(mapOf("f" to text.toByteArray(charset)), classes).keys

    @Test fun theTestsWordsAreFound() {
        assertEquals(setOf("a launch argument"), traces("\u0013-PlainInMemoryStore"))
        assertEquals(setOf("a launch argument"), traces("needs -PlainTestStore"))
        assertEquals(setOf("TestEntry", "plain.args"), traces("com.a.TestEntry\u0000plain.args", Charsets.UTF_16LE))
        assertEquals(setOf("com.a.Probes"), traces("Lcom/a/Probes;"))
        assertEquals(setOf("com.a.ProbesKt"), traces("com.a.ProbesKt -> a.b:"))
        assertEquals(emptySet<String>(), traces("X-Plain-Version -Plainly com.a.ProbesView PlainTeam"))
    }

    @Test fun aFilesClasses() = assertEquals(
        listOf("com.a.A", "com.a.B", "com.a.C", "com.a.OneKt"),
        classesOf("One.kt", "package com.a\n\ninternal object A {\n    class Inner\n}\ndata class B(val a: Int)\nabstract class C\nfun d() = 1\n"),
    )
}
