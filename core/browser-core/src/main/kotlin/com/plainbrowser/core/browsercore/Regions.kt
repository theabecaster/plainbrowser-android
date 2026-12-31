package com.plainbrowser.core.browsercore

import java.text.DateFormatSymbols
import java.util.Locale

/** The names that the phone's own language has for months and countries. The lists of a form may hold them. */
class PhoneWords(val months: List<String>, val shortMonths: List<String>, private val regionName: (String) -> String?) {
    /** The name of a country by its two letters, or null. */
    internal fun region(code: String): String? = regionName(code)

    /** The two letters by the folded name, each with its place in the list of countries. Of two countries with one name the first counts. */
    internal val regionsByName: Map<String, Int> by lazy { Regions.placesByName(regionName) }

    companion object {
        /** The words of a language as the system has them. */
        fun of(locale: Locale): PhoneWords {
            val dates = DateFormatSymbols.getInstance(locale)
            return PhoneWords(dates.months.take(12), dates.shortMonths.take(12)) { code ->
                Locale.Builder().setRegion(code).build().getDisplayCountry(locale).takeIf { it.isNotEmpty() && it != code }
            }
        }
    }
}

/** The spellings that a form may want for a state or a country: a text field takes what the person saved, a list may hold the code or the name. */
internal object Regions {
    /** The states of the US, DC and the Canadian provinces: the lists that most checkout forms have. */
    private val states = listOf(
        "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas", "CA" to "California", "CO" to "Colorado",
        "CT" to "Connecticut", "DE" to "Delaware", "DC" to "District of Columbia", "FL" to "Florida", "GA" to "Georgia", "HI" to "Hawaii",
        "ID" to "Idaho", "IL" to "Illinois", "IN" to "Indiana", "IA" to "Iowa", "KS" to "Kansas", "KY" to "Kentucky", "LA" to "Louisiana",
        "ME" to "Maine", "MD" to "Maryland", "MA" to "Massachusetts", "MI" to "Michigan", "MN" to "Minnesota", "MS" to "Mississippi",
        "MO" to "Missouri", "MT" to "Montana", "NE" to "Nebraska", "NV" to "Nevada", "NH" to "New Hampshire", "NJ" to "New Jersey",
        "NM" to "New Mexico", "NY" to "New York", "NC" to "North Carolina", "ND" to "North Dakota", "OH" to "Ohio", "OK" to "Oklahoma",
        "OR" to "Oregon", "PA" to "Pennsylvania", "PR" to "Puerto Rico", "RI" to "Rhode Island", "SC" to "South Carolina",
        "SD" to "South Dakota", "TN" to "Tennessee", "TX" to "Texas", "UT" to "Utah", "VT" to "Vermont", "VA" to "Virginia",
        "WA" to "Washington", "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming", "AB" to "Alberta", "BC" to "British Columbia",
        "MB" to "Manitoba", "NB" to "New Brunswick", "NL" to "Newfoundland and Labrador", "NS" to "Nova Scotia",
        "NT" to "Northwest Territories", "NU" to "Nunavut", "ON" to "Ontario", "PE" to "Prince Edward Island", "QC" to "Quebec",
        "SK" to "Saskatchewan", "YT" to "Yukon",
    )

    /** What was typed, then the two letters and the name of the state when it is one of [states]. */
    fun spellingsOfState(state: String): List<String> {
        val typed = state.swiftSpacesTrimmed()
        if (typed.isEmpty()) return emptyList()
        val found = states.firstOrNull { (code, name) -> code.equals(typed, ignoreCase = true) || name.equals(typed, ignoreCase = true) }
        return if (found == null) listOf(typed) else listOf(typed, found.first, found.second).distinctBy { it.inOneSpelling() }
    }

    /** Names that people and forms use and that no list of countries has. */
    private val otherNames = mapOf(
        "US" to listOf("USA", "United States of America", "U.S.", "U.S.A.", "America"),
        "GB" to listOf("UK", "Great Britain", "U.K.", "England"),
        "DE" to listOf("Deutschland"),
        "ES" to listOf("España", "Espana"),
        "FR" to listOf("France"),
        "IT" to listOf("Italia"),
        "NL" to listOf("Nederland", "The Netherlands"),
        "BR" to listOf("Brasil"),
        "MX" to listOf("México"),
        "CH" to listOf("Schweiz", "Suisse"),
        "AT" to listOf("Österreich"),
        "KR" to listOf("Korea", "Republic of Korea"),
        "RU" to listOf("Russian Federation"),
    )
    private val codesByOtherName by lazy { otherNames.flatMap { (code, names) -> names.map { nameKey(it) to code } }.toMap() }
    private val englishPlaces by lazy { placesByName(RegionNames.english::get) }

    fun placesByName(name: (String) -> String?): Map<String, Int> {
        val places = HashMap<String, Int>()
        RegionNames.codes.forEachIndexed { place, code -> name(code)?.let { places.putIfAbsent(nameKey(it), place) } }
        return places
    }

    /** The two letters of what a person typed or a form sent ("United States", "usa", "US"), or null when Plain doesn't know it. */
    fun countryCode(text: String, words: PhoneWords): String? {
        val typed = text.swiftSpacesTrimmed()
        if (typed.isEmpty()) return null
        typed.uppercase().let { if (it in RegionNames.english) return it }
        val key = nameKey(typed)
        codesByOtherName[key]?.let { return it }
        // The name in English or in the phone's language; where both have it for two countries, the first in the list.
        return listOfNotNull(englishPlaces[key], words.regionsByName[key]).minOrNull()?.let { RegionNames.codes[it] }
    }

    /** A text field gets the first, the name as people write it on an envelope; a list finds any of them. */
    fun spellingsOfCountry(country: String, words: PhoneWords): List<String> {
        val typed = country.swiftSpacesTrimmed()
        if (typed.isEmpty()) return emptyList()
        val code = countryCode(typed, words) ?: return listOf(typed)
        val name = RegionNames.english.getValue(code)
        return (listOf(name, code, words.region(code) ?: name) + otherNames[code].orEmpty()).distinctBy { it.inOneSpelling() }
    }

    fun countryName(country: String, words: PhoneWords): String = countryCode(country, words)?.let(words::region) ?: country
}
