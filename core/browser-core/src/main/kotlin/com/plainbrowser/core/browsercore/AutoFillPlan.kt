package com.plainbrowser.core.browsercore

/** A form as the page's script reported it and the classifier read it. */
class AutoFillForm(val fields: List<AutoFillField>) {
    val matches: Map<Int, AutoFillMatch> = AutoFillClassifier.classify(fields)

    /** The field with this index; of two the first. */
    internal fun field(index: Int): AutoFillField? = fields.firstOrNull { it.index == index }

    /** What the field can be filled from, or null when Plain fills nothing there. The security code is never filled, so it offers nothing. */
    fun group(index: Int): AutoFillGroup? = matches[index]?.kind?.takeIf { it != AutoFillKind.CardCode }?.let(::group)

    private fun group(kind: AutoFillKind) = if (kind.isCard) AutoFillGroup.Card else AutoFillGroup.Address

    /**
     * The fields that go with the one at [focused]: the same group, the same section, and one set of details. A form with an address to send to and one
     * for the bill is two blocks: where a kind comes round again (a second first name, a second postal code) the next one begins.
     */
    fun block(focused: Int): List<Int> {
        val group = group(focused) ?: return emptyList()
        val section = matches.getValue(focused).section
        val blocks = arrayListOf(ArrayList<Int>())
        val seen = HashSet<AutoFillKind>()
        for (index in fields.map { it.index }) {
            val match = matches[index] ?: continue
            if (group(match.kind) != group || !sameText(match.section, section)) continue
            // The parts of a split card number are one number.
            val isLaterPart = match.kind == AutoFillKind.CardNumber && (match.numberPart?.index ?: 0) > 0
            if (match.kind in seen && !isLaterPart) {
                blocks += ArrayList<Int>()
                seen.clear()
            }
            blocks.last() += index
            seen += match.kind
        }
        return blocks.firstOrNull { focused in it }.orEmpty()
    }

    /** The security code's field of the block, where the keyboard goes after a card was filled. */
    fun securityCodeField(focused: Int): Int? {
        val section = matches[focused]?.section ?: return null
        if (block(focused).isEmpty()) return null
        return fields.firstOrNull { field ->
            val match = matches[field.index]
            match?.kind == AutoFillKind.CardCode && sameText(match.section, section) && field.isVisible && field.isEditable
        }?.index
    }
}

/**
 * One field to fill. For a list of choices there may be more than one value: the script picks the option that fits any of them.
 *
 * @property field its place in the snapshot.
 */
data class AutoFillInstruction(val field: Int, val values: List<String>) {
    /** The values are a person's address or card. */
    override fun toString() = "AutoFillInstruction($field)"
}

/** What a form is filled with. */
sealed interface AutoFillSource {
    data class Address(val address: AutoFillAddress) : AutoFillSource
    data class Card(val card: PaymentCard) : AutoFillSource

    val group: AutoFillGroup get() = if (this is Card) AutoFillGroup.Card else AutoFillGroup.Address
}

object AutoFillPlan {
    /** A phone number shorter than this is not cut to fit. */
    private const val SHORTEST_PHONE = 7

    /**
     * The fields to fill when the person picks [source] while the field at [focused] is open. The rules that keep a fill safe are all decided here from
     * the script's report, and the script checks them again as it fills:
     *
     * - only the block of the focused field, never the whole page;
     * - only fields that a person can see and edit. A hidden, transparent, tiny or far-off field gets nothing: that is how pages steal details;
     * - only empty fields, and the focused one: what the person typed stays;
     * - never the security code.
     */
    fun instructions(source: AutoFillSource, form: AutoFillForm, focused: Int, words: PhoneWords): List<AutoFillInstruction> {
        if (form.group(focused) != source.group) return emptyList()
        return form.block(focused).mapNotNull { index ->
            val field = form.field(index) ?: return@mapNotNull null
            val match = form.matches.getValue(index)
            val isList = field.tag == "select"
            if (match.kind == AutoFillKind.CardCode || !field.isVisible || !field.isEditable) return@mapNotNull null
            if (!field.isEmpty && index != focused && !isList) return@mapNotNull null
            val values = when (source) {
                is AutoFillSource.Address -> source.address.values(match.kind, words)
                is AutoFillSource.Card -> source.card.values(match, words)
            }.filter { it.isNotEmpty() }
            val first = values.firstOrNull() ?: return@mapNotNull null
            if (isList) return@mapNotNull AutoFillInstruction(index, values)
            fitting(first, field.maxLength, match.kind)?.let { AutoFillInstruction(index, listOf(it)) }
        }
    }

    /**
     * A field that is shorter than the text would cut it. A phone with its country code in a field of ten digits goes in without the code; anything else
     * that can't fit is left out.
     */
    private fun fitting(text: String, maxLength: Int?, kind: AutoFillKind): String? {
        if (maxLength == null || text.characterCount() <= maxLength) return text
        val digits = text.numbersOnly().characters()
        val canBeCut = kind == AutoFillKind.Phone && maxLength >= SHORTEST_PHONE && digits.size >= maxLength
        return if (canBeCut) digits.takeLast(maxLength).joinToString("") else null
    }
}

/** What a sent form held that Plain could keep: the person typed it, and the form was sent. */
sealed interface AutoFillCapture {
    data class Address(val address: AutoFillAddress) : AutoFillCapture

    /** Never with a security code: the script doesn't read that field, and nothing here has a place for it. */
    data class Card(val card: PaymentCard) : AutoFillCapture

    companion object {
        /** Reads a sent form, whose fields have a `value`. At most one of each: that of the first block. */
        fun captures(form: AutoFillForm, words: PhoneWords): List<AutoFillCapture> =
            listOfNotNull(cardIn(form)?.let(::Card), addressIn(form, words)?.let(::Address))

        /** The kinds and texts of the first block of [group] where something was typed. */
        private fun typed(form: AutoFillForm, group: AutoFillGroup): List<Pair<AutoFillKind, String>> {
            fun text(field: AutoFillField?) = field?.takeIf { it.isVisible }?.value.orEmpty().swiftTrimmed()
            val start = form.fields.firstOrNull { form.group(it.index) == group && text(form.field(it.index)).isNotEmpty() && it.isVisible } ?: return emptyList()
            // A list that was left alone beside a typed "MM / YY" says nothing about the card.
            return form.block(start.index).map { form.matches.getValue(it).kind to text(form.field(it)) }.filter { it.second.isNotEmpty() }
        }

        private fun hasLetter(text: String) = text.characters().any { isSwiftLetter(it.codePointAt(0)) }

        private fun cardIn(form: AutoFillForm): PaymentCard? {
            val number = StringBuilder()
            var name = ""
            var given = ""
            var family = ""
            var month: Int? = null
            var year: Int? = null
            for ((kind, text) in typed(form, AutoFillGroup.Card)) when (kind) {
                AutoFillKind.CardNumber -> number.append(text.numbersOnly())
                AutoFillKind.CardName -> name = text
                AutoFillKind.CardGivenName -> given = text
                AutoFillKind.CardFamilyName -> family = text
                AutoFillKind.CardExpiry -> CardNumber.expiry(text)?.let {
                    month = it.monthValue
                    year = it.year
                }
                AutoFillKind.CardExpiryMonth -> month = monthNumber(text)
                AutoFillKind.CardExpiryYear -> year = swiftInt(text.numbersOnly())
                else -> {}
            }
            // A name, or a part of one, without a letter is no name: a page that calls its security code a name gets nothing of it kept.
            if (name.isEmpty()) name = listOf(given, family).filter(::hasLetter).joinToString(" ")
            if (!hasLetter(name)) name = ""
            return PaymentCard(number.toString(), month ?: return null, year ?: return null, name).takeIf { it.isValid }
        }

        private fun monthNumber(text: String): Int? {
            swiftInt(text.numbersOnly())?.let { if (it in 1..12) return it }
            val lowered = text.swiftLowercase()
            val month = CardNumber.englishMonths.indexOfFirst { lowered.beginsWith(it.take(3).lowercase()) }
            return if (month < 0) null else month + 1
        }

        private fun addressIn(form: AutoFillForm, words: PhoneWords): AutoFillAddress? {
            var address = AutoFillAddress()
            var hasPlace = false
            for ((kind, text) in typed(form, AutoFillGroup.Address)) {
                // The number of a card in a field of an address is never kept: addresses sync, cards don't.
                val digits = text.numbersOnly()
                if (kind != AutoFillKind.Phone && digits.characterCount() in 13..19 && CardNumber.passesLuhn(digits)) continue
                if (kind == AutoFillKind.PostalCode || kind == AutoFillKind.City) hasPlace = true
                address = address.with(kind, text, words)
            }
            // An address that is worth keeping has a street and a place. The email of a newsletter or the name in a contact form is none.
            return address.takeIf { it.line1.isNotEmpty() && hasPlace }
        }

        private fun AutoFillAddress.with(kind: AutoFillKind, text: String, words: PhoneWords): AutoFillAddress = when (kind) {
            AutoFillKind.Name -> {
                val names = text.splitAt { it == " " }
                val given = if (names.size > 1) names.dropLast(1) else names
                copy(givenName = given.joinToString(" "), familyName = if (names.size > 1) names.last() else "")
            }
            AutoFillKind.GivenName -> copy(givenName = text)
            AutoFillKind.FamilyName -> copy(familyName = text)
            AutoFillKind.Organization -> copy(organization = text)
            AutoFillKind.Email -> copy(email = text)
            AutoFillKind.Phone -> copy(phone = text)
            AutoFillKind.Street -> {
                val lines = text.splitAt { it[0] in "\n\u000B\u000C\r\u0085\u2028\u2029" }.map { it.swiftSpacesTrimmed() }
                copy(line1 = lines.firstOrNull().orEmpty(), line2 = lines.drop(1).joinToString(", "))
            }
            AutoFillKind.Line1 -> copy(line1 = text)
            AutoFillKind.Line2 -> copy(line2 = text)
            AutoFillKind.City -> copy(city = text)
            AutoFillKind.State -> copy(state = text)
            AutoFillKind.PostalCode -> copy(postalCode = text)
            AutoFillKind.Country -> copy(country = AutoFillAddress.countryCode(text, words))
            else -> this
        }
    }
}
