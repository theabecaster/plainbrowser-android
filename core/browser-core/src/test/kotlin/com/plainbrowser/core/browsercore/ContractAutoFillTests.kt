package com.plainbrowser.core.browsercore

import java.time.YearMonth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** autofill-rules.json: fields, fills, what is kept, cards, scans and regions as the pinned iPhone app has them. Read strictly. */
class ContractAutoFillTests {
    private fun small(case: Enum<*>) = case.name.replaceFirstChar { it.lowercase() }

    private fun <T> Given.ifThere(name: String, otherwise: T, read: Given.(String) -> T): T = if (name in rest) read(name) else otherwise

    private fun field(given: Given) = AutoFillField(
        index = given.number("index"), tag = given.text("tag"), type = given.text("type"),
        autocomplete = given.ifThere("autocomplete", "") { text(it) }, name = given.ifThere("name", "") { text(it) }, id = given.ifThere("id", "") { text(it) },
        label = given.ifThere("label", "") { text(it) }, placeholder = given.ifThere("placeholder", "") { text(it) },
        ariaLabel = given.ifThere("aria_label", "") { text(it) }, maxLength = given.ifThere("max_length", null) { number(it) },
        options = given.ifThere("options", emptyList()) { texts(it) }, isVisible = given.ifThere("visible", true) { on(it) },
        isEditable = given.ifThere("editable", true) { on(it) }, isEmpty = given.ifThere("empty", true) { on(it) }, value = given.ifThere("value", null) { text(it) },
    )

    private fun match(given: Given): Pair<Int, List<Any?>> {
        val part = given.ifThere("number_part", null) { name -> Given(any(name)).let { Given.finished(it, AutoFillMatch.NumberPart(it.number("index"), it.number("length"))) } }
        return given.number("index") to listOf(
            given.text("kind"), given.on("declared"), given.ifThere("section", "") { text(it) }, given.ifThere("expiry_format", null) { text(it) },
            given.ifThere("two_digit_year", false) { on(it) }, part,
        )
    }

    private fun members(match: AutoFillMatch) =
        listOf(small(match.kind), match.isDeclared, match.section, match.expiryFormat?.let(::small), match.isTwoDigitYear, match.numberPart)

    private fun address(given: Given) = AutoFillAddress(
        given.text("given_name"), given.text("family_name"), given.text("organization"), given.text("line1"), given.text("line2"), given.text("city"), given.text("state"),
        given.text("postal_code"), given.text("country"), given.text("phone"), given.text("email"), id,
    )

    private fun card(given: Given) = PaymentCard(given.text("number"), given.number("month"), given.number("year"), given.text("holder"), id)

    private fun <T> Given.inside(name: String, read: (Given) -> T): T = Given(any(name)).let { Given.finished(it, read(it)) }

    private val id = newID()
    private var address = AutoFillAddress()
    private var card = PaymentCard("", 1, 2000)

    private fun expectAll(count: Int, items: List<*>) = assertEquals(count, items.size, "the file has other cases than the test knows")

    @Test fun everyCase() {
        val given = Given(contractFile("browser", "autofill-rules.json"))
        given.text("_note")
        address = given.inside("address", ::address)
        card = given.inside("card", ::card)
        expectAll(41, given.each("forms", ::form))
        expectAll(482, given.each("words", ::word))
        expectAll(19, given.each("expiry_formats") { case ->
            val placeholder = case.text("placeholder")
            val length = case.maybeNumber("max_length")
            assertEquals(case.text("format"), small(AutoFillClassifier.expiryFormat(AutoFillField(0, placeholder = placeholder, maxLength = length))), "$placeholder, $length")
        })
        expectAll(20, given.each("sent_forms", ::sentForm))
        expectAll(21, given.each("saves", ::save))
        expectAll(13, given.each("same_address") { case ->
            val name = case.text("name")
            val sent = case.inside("sent", ::address)
            assertEquals(case.on("same"), address.matches(sent), name)
            assertEquals(case.text("title"), sent.title, name)
            assertEquals(case.text("summary"), sent.summary, name)
            assertEquals(case.on("empty"), sent.isEmpty, name)
        })
        expectAll(9, given.each("card_values") { case ->
            val kind = kind(case.text("kind"))
            assertEquals(case.texts("values"), card.values(AutoFillMatch(kind, isDeclared = true), englishWords), "$kind")
        })
        expectAll(CardBrand.entries.size, given.each("brands") { case ->
            val brand = brand(case.text("brand"))
            assertEquals(case.texts("spellings"), brand.spellings, brand.id)
            assertEquals(numbers(case.any("lengths")), brand.lengths, brand.id)
            assertEquals(numbers(case.any("grouping")), brand.grouping, brand.id)
        })
        expectAll(34, given.each("numbers") { case ->
            val number = case.text("number")
            assertEquals(brand(case.text("brand")), CardBrand.of(number), number)
            assertEquals(case.on("luhn"), CardNumber.passesLuhn(number), number)
            assertEquals(case.on("valid"), CardNumber.isValid(number), number)
            assertEquals(case.text("grouped"), CardNumber.grouped(number), number)
        })
        expectAll(17, given.each("dates") { case ->
            val text = case.text("text")
            val date = case.any("date")?.let { value -> Given(value).let { Given.finished(it, YearMonth.of(it.number("year"), it.number("month"))) } }
            assertEquals(date, CardNumber.expiry(text), text)
        })
        val today = YearMonth.parse(given.text("scans_at").dropLast(3))
        expectAll(22, given.each("scans") { case ->
            val lines = case.texts("lines")
            val reading = CardScan.read(lines, today)
            val theirs = listOf(case.maybeText("number"), case.maybeNumber("month"), case.maybeNumber("year"))
            assertEquals(theirs, listOf(reading?.number, reading?.expiryMonth, reading?.expiryYear), "$lines")
        })
        expectAll(6, given.each("states") { case -> case.text("state").let { assertEquals(case.texts("spellings"), Regions.spellingsOfState(it), it) } })
        expectAll(22, given.each("countries") { case ->
            val country = case.text("country")
            assertEquals(case.maybeText("code"), Regions.countryCode(country, englishWords), country)
            assertEquals(case.texts("spellings"), Regions.spellingsOfCountry(country, englishWords), country)
        })
        Given.finished(given, Unit)
    }

    private fun kind(name: String) = AutoFillKind.entries.single { small(it) == name }
    private fun brand(id: String) = CardBrand.entries.single { it.id == id }
    private fun numbers(value: Any?) = (value as List<*>).map { Math.toIntExact(need((it as JsonNumber).whole)) }

    private fun form(case: Given) {
        val name = case.text("name")
        val form = AutoFillForm(case.each("fields", ::field))
        assertEquals(case.each("matches", ::match).toMap(), form.matches.mapValues { members(it.value) }, name)
        val focused = case.each("focused") { at ->
            val index = at.number("index")
            val about = "$name, $index"
            assertEquals(at.maybeText("group"), form.group(index)?.let(::small), about)
            assertEquals(numbers(at.any("block")), form.block(index), about)
            assertEquals(at.maybeNumber("security_code_field"), form.securityCodeField(index), about)
            fun plan(name: String) = at.each(name) { AutoFillInstruction(it.number("field"), it.texts("values")) }.map { it.field to it.values }
            fun ours(source: AutoFillSource) = AutoFillPlan.instructions(source, form, index, englishWords).map { it.field to it.values }
            assertEquals(plan("with_the_address"), ours(AutoFillSource.Address(address)), about)
            assertEquals(plan("with_the_card"), ours(AutoFillSource.Card(card)), about)
            index
        }
        assertEquals(form.matches.keys, focused.toSet(), name)
    }

    /** Each text as the label of one more field in a form with a card number and an address. */
    private fun word(case: Given) {
        val text = case.text("text")
        val behind = listOf("cc-number", "name", "address-line1", "postal-code").mapIndexed { index, token -> AutoFillField(index, autocomplete = token) }
        for (tag in listOf("input", "select", "textarea")) {
            val kind = AutoFillClassifier.classify(behind + AutoFillField(9, tag, label = text))[9]?.kind
            assertEquals(case.maybeText(tag), kind?.let(::small), "$text in $tag")
        }
    }

    private fun sentForm(case: Given) {
        val name = case.text("name")
        val captures = AutoFillCapture.captures(AutoFillForm(case.each("fields", ::field)), englishWords)
        val theirs = case.each("kept") { kept ->
            val key = kept.text("key")
            capture(kept) to key
        }
        fun plain(capture: AutoFillCapture) = when (capture) {
            is AutoFillCapture.Address -> with(capture.address) { listOf(givenName, familyName, organization, line1, line2, city, state, postalCode, country, phone, email) }
            is AutoFillCapture.Card -> with(capture.card) { listOf(number, expiryMonth, expiryYear, holderName) }
        }
        assertEquals(theirs.map { (capture, key) -> plain(capture) to key }, captures.map { plain(it) to AutoFillRules.key(it) }, name)
    }

    private fun capture(given: Given): AutoFillCapture =
        if ("card" in given.rest) AutoFillCapture.Card(given.inside("card", ::card)) else AutoFillCapture.Address(given.inside("address", ::address))

    private fun save(case: Given) {
        val name = case.text("name")
        val cards = case.each("cards") { PaymentCard(it.text("number"), it.number("month"), it.number("year"), it.text("holder")).summary }
        val decision = AutoFillRules.saveDecision(
            case.inside("sent", ::capture), case.each("addresses", ::address), cards, case.on("can_keep_cards"), case.number("passed"), case.texts("asked").toSet(),
            december2026,
        )
        val ours = when (decision) {
            AutoFillRules.SaveDecision.No -> "no"
            is AutoFillRules.SaveDecision.Offer -> if (decision.replacing == null) "offer" else "offer in place of ${cards.indexOfFirst { it.id == decision.replacing }}"
        }
        assertEquals(case.text("decision"), ours, name)
    }
}
