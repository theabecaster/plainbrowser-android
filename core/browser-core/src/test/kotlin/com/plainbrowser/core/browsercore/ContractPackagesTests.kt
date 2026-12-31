package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** packages.json: the codes in a text, in the field and in the address of a carrier's page, as the pinned iPhone app found them. Read strictly. */
class ContractPackagesTests {
    private fun code(value: Any?): PackageCode? = value?.let {
        val given = Given(it)
        val code = PackageCode(
            TextPlace(given.number("at"), given.number("length")), given.text("written"), given.text("key"), PackageCarrier(given.text("carrier")),
            given.on("strong"),
        )
        Given.finished(given, code)
    }

    private fun codes(value: Any?): List<PackageCode> = (value as List<*>).map { need(code(it)) }

    /** Their description hides the code, so the lists are compared by their members. */
    private fun assertCodes(theirs: List<PackageCode?>, ours: List<PackageCode?>, about: String) {
        fun members(codes: List<PackageCode?>) = codes.map { it?.run { listOf(place, written, key, carrier, isStrong) } }
        assertEquals(members(theirs), members(ours), about)
    }

    private fun expectAll(count: Int, items: List<*>) = assertEquals(count, items.size, "the file has other cases than the test knows")

    @Test fun everyCase() {
        val given = Given(contractFile("browser", "packages.json"))
        given.text("_note")
        expectAll(126, given.each("texts", ::text))
        expectAll(148, given.each("typed") { case -> case.text("text").let { assertCodes(listOf(code(case.any("code"))), listOf(PackageCodes.typed(it)), it) } })
        expectAll(101, given.each("pages") { case -> case.text("address").let { assertCodes(listOf(code(case.any("code"))), listOf(PackagePages.code(it)), it) } })
        expectAll(16, given.each("carriers", ::carrier))
        expectAll(11, given.each("names_of_the_reader") { case ->
            val name = case.text("name")
            assertEquals(case.maybeText("carrier"), PackageCarrier.namedByReader(name)?.id, name)
        })
        expectAll(36, given.each("shortened") { case -> case.text("key").let { assertEquals(case.text("short"), PackageCode.shortened(it), it) } })
        Given.finished(given, Unit)
    }

    private fun text(case: Given) {
        val text = case.text("text")
        val found = PackageCodes.recognize(text)
        val weak = PackageCodes.indexable(text)
        assertEquals(case.on("might_contain"), PackageCodes.mightContain(text), text)
        assertEquals(case.on("has_cue_word"), PackageCodes.hasCueWord(text), text)
        assertEquals(case.on("needs_agreement"), PackageCodes.needsAgreement(text), text)
        assertCodes(codes(case.any("recognized")), found, text)
        assertCodes(codes(case.any("indexable")), weak, text)
        case.each("with_the_reader_saying") { said ->
            val carrier = said.text("carrier")
            val readings = weak.map { PackageReading(it.place, carrier, it.written) }
            assertCodes(codes(said.any("recognized")), PackageCodes.recognize(text, readings), "$text, $carrier")
        }.let { assertEquals(if (weak.isEmpty()) 0 else 3, it.size, text) }
        val without = found.firstOrNull()?.let { PackageCodes.recognize(text, excluded = listOf(TextPlace(it.place.at, 1))) }
        val theirs = case.any("without_the_first")
        assertEquals(theirs == null, without == null, text)
        if (theirs != null) assertCodes(codes(theirs), need(without), text)
        assertCodes(listOf(code(case.any("code_only"))), listOf(PackageCodes.codeOnly(text, found)), text)
    }

    private fun carrier(case: Given) {
        val id = case.text("carrier")
        val carrier = PackageCarrier(id)
        // The two names that are words of a language are null there.
        val name = case.maybeText("name") ?: mapOf("other" to "Package", "post(JP)" to "Post").getValue(id)
        assertEquals(name, english(carrier.name), id)
        assertEquals(case.on("known"), carrier.isKnown, id)
        assertEquals(case.maybeText("page"), carrier.trackingPage, id)
        assertEquals(case.maybeText("address_of_AB123"), carrier.trackingUrl("AB123"), id)
        assertEquals(case.maybeText("address_of_a_bad_code"), carrier.trackingUrl("1Z&x=1"), id)
    }
}
