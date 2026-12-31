package com.plainbrowser.core.browsercore

import java.time.YearMonth
import java.util.UUID

/**
 * A payment card. The security code is not here and never will be, because Plain never stores it. Nothing of a card but its brand and its last four
 * digits may be shown without asking who holds the phone, and nothing of it is written to a log.
 *
 * @property number digits only.
 * @property expiryYear four digits.
 */
@ConsistentCopyVisibility
data class PaymentCard private constructor(
    val id: UUID,
    val number: String,
    val expiryMonth: Int,
    val expiryYear: Int,
    val holderName: String,
) {
    val brand: CardBrand get() = CardBrand.of(number)
    val lastFour: String get() = number.characters().takeLast(4).joinToString("")

    /** Whether a card can have this number (the right length for its brand and a valid check digit), and its month exists. */
    val isValid: Boolean get() = CardNumber.isValid(number) && expiryMonth in 1..12 && expiryYear in CardNumber.years

    val summary: PaymentCardSummary get() = PaymentCardSummary(id, brand, lastFour, expiryMonth, expiryYear)

    override fun toString() = "PaymentCard"

    /** The text for a field, with other spellings for a list of choices. */
    fun values(match: AutoFillMatch, words: PhoneWords): List<String> {
        val month = twoDigits(expiryMonth)
        val year = expiryYear.toString()
        val shortYear = year.takeLast(2)
        val names = holderName.split(' ').filter { it.isNotEmpty() }
        return when (match.kind) {
            AutoFillKind.CardNumber -> listOf(match.numberPart?.let { CardNumber.part(it.index, number, it.length) } ?: number)
            AutoFillKind.CardName -> listOf(holderName)
            AutoFillKind.CardGivenName -> listOf(names.firstOrNull().orEmpty())
            AutoFillKind.CardFamilyName -> listOf(names.drop(1).joinToString(" "))
            AutoFillKind.CardExpiry -> listOf(
                when (match.expiryFormat ?: CardExpiryFormat.MonthSlashYear2) {
                    CardExpiryFormat.MonthSlashYear2 -> "$month/$shortYear"
                    CardExpiryFormat.MonthSlashYear4 -> "$month/$year"
                    CardExpiryFormat.MonthYear2 -> month + shortYear
                    CardExpiryFormat.MonthYear4 -> month + year
                    CardExpiryFormat.IsoMonth -> "$year-$month"
                },
            )
            AutoFillKind.CardExpiryMonth -> {
                val english = CardNumber.englishMonths.getOrNull(expiryMonth - 1)
                val spellings = listOf(english, english?.take(3), words.months.getOrNull(expiryMonth - 1), words.shortMonths.getOrNull(expiryMonth - 1))
                listOf(month, expiryMonth.toString()) + spellings.filterNotNull()
            }
            AutoFillKind.CardExpiryYear -> if (match.isTwoDigitYear) listOf(shortYear, year) else listOf(year, shortYear)
            AutoFillKind.CardType -> brand.spellings
            else -> emptyList()
        }
    }

    companion object {
        /** @param expiryYear of two digits or four. */
        operator fun invoke(number: String, expiryMonth: Int, expiryYear: Int, holderName: String = "", id: UUID = UUID.randomUUID()) =
            PaymentCard(id, number.numbersOnly(), expiryMonth, if (expiryYear < 100) 2000 + expiryYear else expiryYear, holderName)
    }
}

/** What Plain shows of a card without asking who holds the phone: never its number. */
data class PaymentCardSummary(val id: UUID, val brand: CardBrand, val lastFour: String, val expiryMonth: Int, val expiryYear: Int) {
    /** "Visa •••• 4242", as Wallet and Safari write a card. */
    val title: Localized
        get() = if (brand == CardBrand.Unknown) Localized("Card •••• %@", lastFour) else Localized.asWritten("${brand.brandName} •••• $lastFour")

    /** The shorter form of the bar: "•••• 4242". */
    val shortTitle: String get() = "•••• $lastFour"

    /** "Expires 03/29", or "Expired 03/24". */
    fun expiryLine(today: YearMonth): Localized {
        val text = "${twoDigits(expiryMonth)}/${twoDigits(expiryYear % 100)}"
        return if (isExpired(today)) Localized("Expired %@", text) else Localized("Expires %@", text)
    }

    /** A card is good through the last day of its month. */
    fun isExpired(today: YearMonth): Boolean = expiryYear < today.year || expiryYear == today.year && expiryMonth < today.monthValue

    override fun toString() = "PaymentCardSummary"
}

/** With the digits 0 to 9 in every language, as forms want them. */
private fun twoDigits(number: Int) = number.toString().padStart(2, '0')

/**
 * @property id as it is stored and remembered; the iPhone uses the same.
 * @property brandName a proper name, the same in every language.
 * @property spellings how a list of "card type" may name the brand.
 * @property lengths how many digits a number of the brand can have.
 */
enum class CardBrand(val id: String, internal val brandName: String, internal val spellings: List<String>, internal val lengths: List<Int>) {
    Visa("visa", "Visa", listOf("Visa", "VI", "001"), listOf(13, 16, 19)),
    Mastercard("mastercard", "Mastercard", listOf("Mastercard", "Master Card", "MC", "002"), listOf(16)),
    Amex("amex", "Amex", listOf("American Express", "Amex", "AX", "AE", "003"), listOf(15)),
    Discover("discover", "Discover", listOf("Discover", "DI", "DS", "004"), listOf(16, 19)),
    Diners("diners", "Diners Club", listOf("Diners Club", "Diners", "DC"), listOf(14, 16, 19)),
    Jcb("jcb", "JCB", listOf("JCB"), listOf(16, 17, 18, 19)),
    UnionPay("unionPay", "UnionPay", listOf("UnionPay", "China UnionPay", "CUP"), listOf(16, 17, 18, 19)),
    Maestro("maestro", "Maestro", listOf("Maestro"), (12..19).toList()),
    Unknown("unknown", "", emptyList(), (12..19).toList()),
    ;

    /** The name for a person; "Card" for a brand that Plain doesn't know. */
    val title: Localized get() = if (this == Unknown) Localized("Card") else Localized.asWritten(brandName)

    /** How the digits are grouped when written out: Amex 4-6-5, the others in fours. */
    val grouping: List<Int> get() = if (this == Amex) listOf(4, 6, 5) else listOf(4, 4, 4, 4, 3)

    companion object {
        /** From the first digits: the ranges of ISO/IEC 7812, as the networks publish them. */
        fun of(number: String): CardBrand {
            val digits = number.numbersOnly().characters()
            fun first(count: Int) = if (digits.size < count) -1 else swiftInt(digits.take(count).joinToString("")) ?: -1
            val two = first(2)
            val three = first(3)
            val four = first(4)
            return when {
                digits.size < 2 -> Unknown
                digits[0] == "4" -> Visa
                two in 51..55 || four in 2221..2720 -> Mastercard
                two == 34 || two == 37 -> Amex
                four == 6011 || two == 65 || three in 644..649 || first(6) in 622126..622925 -> Discover
                four in 3528..3589 -> Jcb
                three in 300..305 || two == 36 || two == 38 || two == 39 -> Diners
                two == 62 -> UnionPay
                two == 50 || two in 56..58 || two == 63 || two == 67 -> Maestro
                else -> Unknown
            }
        }
    }
}

object CardNumber {
    /** The years that an expiry can name. */
    internal val years = 2000..2099

    /**
     * The check digit that every payment card number has (ISO/IEC 7812, Luhn's formula). A digit is whatever Unicode knows as a whole number, raised
     * or of any script, so that no card hides in an address; any other sign fails.
     */
    fun passesLuhn(number: String): Boolean {
        val digits = number.characters().map { (if (it.codePointCount(0, it.length) == 1) wholeNumber(it.codePointAt(0)) else null) ?: return false }
        if (digits.isEmpty()) return false
        val sum = digits.asReversed().withIndex().sumOf { (place, digit) -> if (place % 2 == 0) digit else if (digit > 4) digit * 2 - 9 else digit * 2 }
        return sum % 10 == 0L
    }

    fun isValid(number: String): Boolean {
        val digits = number.characters()
        return digits.all { isSwiftNumber(it.codePointAt(0)) } && digits.size in CardBrand.of(number).lengths && passesLuhn(number) &&
            // Sixteen zeros pass the formula and are nobody's card.
            digits.distinctBy { it.inOneSpelling() }.size > 1
    }

    /** "4242 4242 4242 4242", for a field in Settings and for reading back. */
    fun grouped(number: String): String {
        val digits = number.numbersOnly().characters()
        var at = 0
        return CardBrand.of(number).grouping.mapNotNull { size ->
            digits.drop(at).take(size).joinToString("").ifEmpty { null }.also { at += size }
        }.joinToString(" ")
    }

    /** The digits that one field of a split number takes. */
    internal fun part(index: Int, number: String, length: Int): String = number.characters().drop(index * length).take(length).joinToString("")

    internal val englishMonths =
        listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** Reads an expiry as a person or a form writes it: "03/29", "3 / 2029", "0329", "2029-03". */
    fun expiry(text: String): YearMonth? {
        val parts = text.splitAt { !isSwiftNumber(it.codePointAt(0)) }
        val (month, year) = when {
            parts.size == 2 && parts[0].characterCount() == 4 -> parts[1] to parts[0]
            parts.size == 2 -> parts[0] to parts[1]
            parts.size == 1 && parts[0].characterCount().let { it == 4 || it == 6 } -> parts[0].firstCharacters(2).let { it to parts[0].substring(it.length) }
            else -> return null
        }
        return yearMonth(swiftInt(month) ?: return null, swiftInt(year) ?: return null)
    }

    /** The month of a card, by a year of two digits or four; null when no card can have it. */
    internal fun yearMonth(month: Int, year: Int): YearMonth? {
        val whole = if (year < 100) 2000 + year else year
        return if (month in 1..12 && whole in years) YearMonth.of(whole, month) else null
    }
}
