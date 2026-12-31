package com.plainbrowser.core.browsercore

import java.util.regex.Pattern

// Package tracking codes (docs/research/tracking-codes.md): Plain's own rules, after the patterns and checksums of the MIT-licensed
// jkeen/tracking_number_data (its notice is in the iOS docs/decisions.md, "Tracking codes"). Pure, and called off the main thread.

/** A piece of a text, in UTF-16 units. */
data class TextPlace(val at: Int, val length: Int) {
    val end: Int get() = at + length

    fun overlaps(other: TextPlace): Boolean = maxOf(at, other.at) < minOf(end, other.end)

    fun holds(other: TextPlace): Boolean = at <= other.at && other.end <= end
}

/**
 * A carrier, by Plain's id: `ups`, `usps`, `fedex`, `dhl`, `amazon`, `correos`, `correosMX`, `estafeta`, `canadaPost`, or `post(XX)` for the
 * post of another country (an S10 code). The iPhone and Plain's server use the same ids.
 */
@JvmInline
value class PackageCarrier(val id: String) {
    /**
     * The carrier's name as people know it: a proper name, the same in every language. A carrier that this build doesn't know (synced from a
     * later one) reads "Post" for the post of a country, else its id; a code with no carrier reads "Package".
     */
    val name: Localized
        get() = when {
            entry != null -> Localized.asWritten(entry!!.name)
            this == OTHER -> Localized("Package")
            id.startsWith("post(") -> Localized("Post")
            else -> Localized.asWritten(id)
        }

    /** The carrier's own page for [key], never a neutral tracker's; null when no address of the carrier takes the code. */
    fun trackingUrl(key: String): String? {
        val template = entry?.template ?: return null
        return if (key.all(::isAsciiLetterOrDigit)) template.replace("%s", key) else null
    }

    /** The carrier's tracking page without the code, where the code is pasted: the tap opens it and copies the code. */
    val trackingPage: String? get() = entry?.page

    /** Whether Plain knows this carrier: a package synced from a later build may name one it doesn't. */
    val isKnown: Boolean get() = entry != null

    private val entry: Entry? get() = table[id]

    /** @property template `%s` stands for the code; null when no address takes it. */
    private class Entry(val name: String, val template: String?, val page: String)

    companion object {
        val UPS = PackageCarrier("ups")
        val USPS = PackageCarrier("usps")
        val FEDEX = PackageCarrier("fedex")
        val DHL = PackageCarrier("dhl")
        val AMAZON = PackageCarrier("amazon")
        val CORREOS = PackageCarrier("correos")
        val CORREOS_MX = PackageCarrier("correosMX")
        val ESTAFETA = PackageCarrier("estafeta")
        val CANADA_POST = PackageCarrier("canadaPost")

        fun post(country: String) = PackageCarrier("post(${country.uppercase()})")

        /** A code saved by hand that none of Plain's rules know ([PackageCodes.typed]): no carrier and no page. Track searches for the code. */
        val OTHER = PackageCarrier("other")

        private val table = mapOf(
            "ups" to Entry("UPS", "https://www.ups.com/track?tracknum=%s", "https://www.ups.com/track"),
            "usps" to Entry("USPS", "https://tools.usps.com/go/TrackConfirmAction?tLabels=%s", "https://tools.usps.com/go/TrackConfirmAction"),
            "fedex" to Entry("FedEx", "https://www.fedex.com/fedextrack/?trknbr=%s", "https://www.fedex.com/fedextrack/"),
            "dhl" to Entry(
                "DHL",
                "https://www.dhl.com/global-en/home/tracking/tracking-express.html?submit=1&tracking-id=%s",
                "https://www.dhl.com/global-en/home/tracking.html",
            ),
            "amazon" to Entry("Amazon", "https://track.amazon.com/tracking/%s", "https://track.amazon.com"),
            "correos" to Entry(
                "Correos",
                "https://www.correos.es/es/es/herramientas/localizador/envios/detalle?tracking-number=%s",
                "https://www.correos.es/es/es/herramientas/localizador/envios",
            ),
            "correosMX" to Entry(
                "Correos de México", null, "https://www.correosdemexico.gob.mx/SSLServicios/SeguimientoEnvio/Seguimiento.aspx",
            ),
            "estafeta" to Entry("Estafeta", null, "https://www.estafeta.com/rastrear-envio"),
            "canadaPost" to Entry(
                "Canada Post",
                "https://www.canadapost-postescanada.ca/track-reperage/en#/search?searchFor=%s",
                "https://www.canadapost-postescanada.ca/track-reperage/en",
            ),
            "post(GB)" to Entry(
                "Royal Mail", "https://www.royalmail.com/track-your-item#/tracking-results/%s", "https://www.royalmail.com/track-your-item",
            ),
            "post(DE)" to Entry(
                "Deutsche Post",
                "https://www.dhl.de/de/privatkunden/pakete-empfangen/verfolgen.html?piececode=%s",
                "https://www.dhl.de/de/privatkunden/pakete-empfangen/verfolgen.html",
            ),
            "post(FR)" to Entry(
                "La Poste", "https://www.laposte.fr/outils/suivre-vos-envois?code=%s", "https://www.laposte.fr/outils/suivre-vos-envois",
            ),
            "post(AR)" to Entry("Correo Argentino", null, "https://www.correoargentino.com.ar/formularios/e-commerce"),
        )

        /** The post that the country at the end of an S10 code names, when Plain has its page. */
        internal fun s10Post(country: String): PackageCarrier? = when (country) {
            "US" -> USPS
            "ES" -> CORREOS
            "MX" -> CORREOS_MX
            "CA" -> CANADA_POST
            "GB", "DE", "FR", "AR" -> post(country)
            else -> null
        }

        /** Plain's carrier for the name that the phone's own reader of tracking numbers gives, when it is one Plain knows. */
        fun namedByReader(name: String): PackageCarrier? {
            val key = nameKey(name)
            return when {
                "usps" in key || "postal service" in key -> USPS
                "ups" in key -> UPS
                "fedex" in key -> FEDEX
                "dhl" in key -> DHL
                "amazon" in key -> AMAZON
                "estafeta" in key -> ESTAFETA
                "canada" in key -> CANADA_POST
                "correos de mexico" in key -> CORREOS_MX
                "correos" in key -> CORREOS
                else -> null
            }
        }
    }
}

/**
 * A code found in a text. It is private: it names what a person bought and where it goes, so it is never written to a log.
 *
 * @property written as in the text, with its spaces and dashes.
 * @property key in capitals, without spaces and dashes: the same package wherever it is written.
 * @property isStrong letters or a fixed start, and a check: recognized anywhere. Otherwise only digits, or no check: recognized only when the
 *   phone's own reader agrees and a cue word stands by it.
 */
data class PackageCode(val place: TextPlace, val written: String, val key: String, val carrier: PackageCarrier, val isStrong: Boolean) {
    val trackingUrl: String? get() = carrier.trackingUrl(key)

    override fun toString() = "PackageCode(${carrier.id}, ${place.length} units)"

    companion object {
        /** The code for a row or a strip: the start and the end, the middle cut ("1Z99…6784"). */
        fun shortened(key: String): String {
            val characters = key.characters()
            if (characters.size <= 12) return key
            return characters.take(4).joinToString("") + "…" + characters.takeLast(4).joinToString("")
        }
    }
}

/** What the phone's own reader of tracking numbers said about a text: the agreement that a weak code needs. */
data class PackageReading(val place: TextPlace, val carrier: String, val number: String) {
    override fun toString() = "PackageReading(${place.length} units)"
}

object PackageCodes {
    /** In capitals, without spaces and dashes. */
    fun key(written: String): String = written.filter { it != ' ' && it != '-' && it != '\u00A0' }.uppercase()

    /** The cheap check before any rule: `packageMinimumDigits` ASCII digits somewhere in the text. */
    fun mightContain(text: String): Boolean {
        var digits = 0
        for (c in text) if (c in '0'..'9' && ++digits >= FixedChoices.packageMinimumDigits) return true
        return false
    }

    /** Whether one of `packageCueWords` is in the text, as a word of its own. */
    fun hasCueWord(text: String): Boolean =
        nameKey(text).splitAt { !isSwiftLetter(it.codePointAt(0)) }.any { it in FixedChoices.packageCueWords }

    /**
     * The codes in the text, in order and never over each other: the strong ones always, the weak ones only when a cue word is in the text and
     * [readings] has the same number at the same place. Codes in an [excluded] place (a web link of the text) belong to the link.
     */
    fun recognize(text: String, readings: List<PackageReading> = emptyList(), excluded: List<TextPlace> = emptyList()): List<PackageCode> {
        if (!mightContain(text)) return emptyList()
        val all = candidates(text, excluded)
        if (all.all { it.isStrong }) return all
        val hasCue = hasCueWord(text)
        return all.mapNotNull { code ->
            if (code.isStrong) return@mapNotNull code
            if (!hasCue) return@mapNotNull null
            val reading = readings.firstOrNull { it.place.holds(code.place) && key(it.number) == code.key } ?: return@mapNotNull null
            // The reader's carrier decides when it is one that Plain knows for a code of this length.
            val named = PackageCarrier.namedByReader(reading.carrier)
            if (named != null && named in weakCarriers(code.key)) code.copy(carrier = named) else code
        }
    }

    /** Whether the text has a weak code that only the phone's own reader can confirm, and a cue word: the one case worth asking it. */
    fun needsAgreement(text: String, excluded: List<TextPlace> = emptyList()): Boolean =
        mightContain(text) && hasCueWord(text) && candidates(text, excluded).any { !it.isStrong }

    /**
     * Every code that the text could hold, for the index of mentions: the strong ones, and the weak ones with a cue word. Nobody has to agree
     * here, because the index is only asked about codes that a person saved.
     */
    fun indexable(text: String): List<PackageCode> {
        if (!mightContain(text)) return emptyList()
        val all = candidates(text, emptyList())
        return if (all.all { it.isStrong } || hasCueWord(text)) all else all.filter { it.isStrong }
    }

    /**
     * The one code that the text is, white space aside, among the [codes] found in it: a message that is only a tracking code shows as the
     * package alone, without a text bubble. Null when the text holds anything else.
     */
    fun codeOnly(text: String, codes: List<PackageCode>): PackageCode? {
        val code = codes.singleOrNull() ?: return null
        if (code.place.at < 0 || code.place.length < 0 || code.place.end > text.length) return null
        val isAlone = text.substring(0, code.place.at).splitToWords().isEmpty() && text.substring(code.place.end).splitToWords().isEmpty()
        return if (isAlone) code else null
    }

    /**
     * A code that was typed or pasted into Packages. The person says it is one, so a weak form needs nobody's agreement: its own check is
     * enough when it is all that was entered (spaces and dashes are fine) or when a cue word stands by it. A strong form is found anywhere. When
     * no rule knows it, one run of letters and digits with the shape of a code (`packageTypedLength`, `packageTypedMinimumDigits`) is a code
     * without a carrier. Null for anything else.
     */
    fun typed(input: String): PackageCode? {
        val trimmed = input.swiftTrimmed()
        // A pasted message is a few lines; the text of a page is no code.
        if (trimmed.isEmpty() || trimmed.length > FixedChoices.packageTypedInputLimit) return null
        val whole = TextPlace(0, trimmed.length)
        val found = candidates(trimmed, emptyList())
        found.firstOrNull { it.isStrong }?.let { return it }
        found.firstOrNull()?.let { if (it.place == whole || hasCueWord(trimmed)) return it }
        // Typed in groups ("1234 5678 9012"): the weak forms are digits in a row.
        val compact = key(trimmed)
        if (compact.isEmpty() || !compact.all { it in '0'..'9' || it in 'A'..'Z' }) return null
        // One code written in groups, not words around a number ("Call me 986578788855"): every group has a digit, or is a short start or end of
        // letters ("LX", "US").
        val groups = trimmed.split(' ', '-', '\u00A0').filter { it.isNotEmpty() }
        if (!groups.all { group -> group.any { it in '0'..'9' } || group.characterCount() <= 3 }) return null
        if (compact != trimmed) {
            val grouped = candidates(compact, emptyList()).firstOrNull()
            if (grouped != null && grouped.place == TextPlace(0, compact.length)) return grouped.copy(place = whole, written = trimmed)
        }
        if (compact.length !in FixedChoices.packageTypedLength) return null
        if (compact.count { it in '0'..'9' } < FixedChoices.packageTypedMinimumDigits) return null
        return PackageCode(whole, trimmed, compact, PackageCarrier.OTHER, isStrong = false)
    }

    // Rules

    /** @property carrier the carrier of a key that passes the check of its form, or null. */
    private class Rule(body: String, val isStrong: Boolean, val carrier: (String) -> PackageCarrier?) {
        /** Not inside a longer run of letters and digits. */
        val form: Pattern = Pattern.compile("(?<![$LETTER$DIGIT])$body(?![$LETTER$DIGIT])")
    }

    private const val DIGIT = "0-9"

    /** Small letters too, and the two signs that are an "s" and a "k" when case is ignored, as the iPhone's patterns read them. */
    private const val LETTER = "A-Za-z\u017F\u212A"

    /** One space or dash between two signs of a strong code ("1Z 999 AA1 …"). */
    private const val GAP = "[ \\-]?"

    /** Strong forms first and the longest first, then the weak ones, which have no gaps. */
    private val rules = listOf(
        Rule("1[Zz](?:$GAP[$DIGIT$LETTER]){16}", isStrong = true) { if (ups(it)) PackageCarrier.UPS else null },
        Rule("9[2-5](?:$GAP[$DIGIT]){20}", isStrong = true) { if (mod10(it)) PackageCarrier.USPS else null },
        Rule("[Pp][Qq](?:$GAP[$DIGIT$LETTER]){21}", isStrong = true) { key ->
            if (key.count { it in '0'..'9' } >= 15) PackageCarrier.CORREOS else null
        },
        Rule("[Tt][Bb][AaCcMm](?:$GAP[$DIGIT]){12}", isStrong = true) { PackageCarrier.AMAZON },
        Rule("[$LETTER]{2}(?:$GAP[$DIGIT]){9}$GAP[$LETTER]{2}", isStrong = true, ::s10),
        // Estafeta's guía: 22 letters and digits, both present, with no published check.
        Rule("[$DIGIT$LETTER]{22}", isStrong = false) { key ->
            if (key.any { it in '0'..'9' } && key.any { it !in '0'..'9' }) PackageCarrier.ESTAFETA else null
        },
        Rule("[$DIGIT]{15}", isStrong = false) { if (mod10(it)) PackageCarrier.FEDEX else null },
        Rule("[$DIGIT]{12}", isStrong = false) { if (fedex12(it)) PackageCarrier.FEDEX else null },
        Rule("[$DIGIT]{10}", isStrong = false) { if (dhl10(it)) PackageCarrier.DHL else null },
    )

    /** The carriers that a weak key fits by its length, for the phone's own reader to choose among. */
    private fun weakCarriers(key: String): List<PackageCarrier> = when (key.length) {
        10 -> listOf(PackageCarrier.DHL)
        12, 15 -> listOf(PackageCarrier.FEDEX)
        22 -> listOf(PackageCarrier.ESTAFETA)
        else -> emptyList()
    }

    private fun candidates(text: String, excluded: List<TextPlace>): List<PackageCode> {
        val taken = excluded.toMutableList()
        val found = ArrayList<PackageCode>()
        for (rule in rules) {
            val matches = rule.form.matcher(text)
            while (matches.find()) {
                val place = TextPlace(matches.start(), matches.end() - matches.start())
                if (taken.any { it.overlaps(place) }) continue
                val written = matches.group()
                val key = key(written)
                val carrier = rule.carrier(key) ?: continue
                taken += place
                found += PackageCode(place, written, key, carrier, rule.isStrong)
            }
        }
        return found.sortedBy { it.place.at }
    }

    // Checks

    /** A sign's value for the UPS check: a digit, or a letter as UPS counts it (A is 2). */
    private fun value(c: Char): Int = if (c in '0'..'9') c - '0' else (c.code - 3) % 10

    /** UPS: the 15 signs after "1Z", those at odd places once and those at even places twice, mod 10. */
    private fun ups(key: String): Boolean {
        // The check is a digit: a letter there would pass through `value` (G is 8).
        if (key.length != 18 || !key.all(::isAsciiLetterOrDigit) || key[17] !in '0'..'9') return false
        val sum = (2..16).sumOf { value(key[it]) * (if (it % 2 == 1) 2 else 1) }
        return (10 - sum % 10) % 10 == value(key[17])
    }

    /** Mod 10 with the weights 3 and 1 from the right, before the check digit (USPS IMpb and FedEx Ground). */
    private fun mod10(key: String): Boolean {
        val sum = key.dropLast(1).reversed().withIndex().sumOf { (at, c) -> (c - '0') * (if (at % 2 == 0) 3 else 1) }
        return (10 - sum % 10) % 10 == key.last() - '0'
    }

    private val s10Weights = intArrayOf(8, 6, 4, 2, 3, 5, 9, 7)

    /** UPU S10: 11 less the weighted sum mod 11 (10 is 0, 11 is 5). The country must be one whose post Plain has a page for. */
    private fun s10(key: String): PackageCarrier? {
        if (key.length != 13 || !key.all(::isAsciiLetterOrDigit)) return null
        val sum = s10Weights.indices.sumOf { (key[2 + it] - '0') * s10Weights[it] }
        val check = when (val left = 11 - sum % 11) {
            10 -> 0
            11 -> 5
            else -> left
        }
        return if (check == key[10] - '0') PackageCarrier.s10Post(key.takeLast(2)) else null
    }

    private val expressWeights = intArrayOf(3, 1, 7)

    /** FedEx Express: the weights 3, 1 and 7 from the left over the first 11 digits, mod 11, mod 10. */
    private fun fedex12(key: String): Boolean {
        val sum = (0 until 11).sumOf { (key[it] - '0') * expressWeights[it % 3] }
        return sum % 11 % 10 == key[11] - '0'
    }

    /** DHL Express: the first nine digits as a number, mod 7, are the last. */
    private fun dhl10(key: String): Boolean = key.take(9).toInt() % 7 == key[9] - '0'
}

internal fun isAsciiLetterOrDigit(c: Char): Boolean = c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z'
