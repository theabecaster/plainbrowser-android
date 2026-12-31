package com.plainbrowser.core.browsercore

import java.util.UUID

/**
 * A person's contact details for forms: one saved address. It is private, so it is never written to a log.
 *
 * @property country the two letters of ISO 3166 ("US"), or what the person typed when Plain doesn't know it.
 */
data class AutoFillAddress(
    val givenName: String = "",
    val familyName: String = "",
    val organization: String = "",
    val line1: String = "",
    val line2: String = "",
    val city: String = "",
    val state: String = "",
    val postalCode: String = "",
    val country: String = "",
    val phone: String = "",
    val email: String = "",
    val id: UUID = UUID.randomUUID(),
) {
    val fullName: String get() = listOf(givenName, familyName).filter { it.isNotEmpty() }.joinToString(" ")

    /** Nothing worth saving or filling. A country alone is nothing. */
    val isEmpty: Boolean
        get() = listOf(givenName, familyName, organization, line1, line2, city, state, postalCode, phone, email).all { it.swiftSpacesTrimmed().isEmpty() }

    /** The words of the suggestion: the name, else the street, else the email. */
    val title: String get() = listOf(fullName, line1, email, phone).firstOrNull { it.isNotEmpty() }.orEmpty()

    /** The line under the name in Settings: the street and the city. */
    val summary: String
        get() {
            val place = listOf(line1, city).filter { it.isNotEmpty() }.joinToString(", ")
            if (fullName.isNotEmpty() && place.isNotEmpty()) return place
            return listOf(email, phone).firstOrNull { it.isNotEmpty() && !sameText(it, title) }.orEmpty()
        }

    /**
     * The same details, whatever their capitals and spaces: a form that sends them again is no new address. Every detail that [other] has, this one has
     * too; a form may send fewer.
     */
    fun matches(other: AutoFillAddress): Boolean {
        fun key(text: String) = text.swiftLowercase().lettersAndNumbers()
        fun details(address: AutoFillAddress) = with(address) { listOf(givenName, familyName, line1, line2, city, postalCode, email) }.map(::key)
        val sentPhone = key(other.phone).characters()
        return details(this).zip(details(other)).all { (mine, theirs) -> theirs.isEmpty() || mine == theirs } &&
            key(phone).characters().takeLast(minOf(7, sentPhone.size)) == sentPhone.takeLast(7)
    }

    /**
     * The text for a field, and other spellings that a list of choices may use (a state as "CA" or "California", a country as "US" or "United
     * States"). Empty texts when the address has nothing for it.
     */
    fun values(kind: AutoFillKind, words: PhoneWords): List<String> = when (kind) {
        AutoFillKind.Name -> listOf(fullName)
        AutoFillKind.GivenName -> listOf(givenName)
        AutoFillKind.FamilyName -> listOf(familyName)
        AutoFillKind.Organization -> listOf(organization)
        AutoFillKind.Email -> listOf(email)
        AutoFillKind.Phone -> listOf(phone)
        AutoFillKind.Street -> listOf(listOf(line1, line2).filter { it.isNotEmpty() }.joinToString("\n"))
        AutoFillKind.Line1 -> listOf(line1)
        AutoFillKind.Line2 -> listOf(line2)
        AutoFillKind.City -> listOf(city)
        AutoFillKind.State -> Regions.spellingsOfState(state)
        AutoFillKind.PostalCode -> listOf(postalCode)
        AutoFillKind.Country -> Regions.spellingsOfCountry(country, words)
        else -> emptyList()
    }

    override fun toString() = "AutoFillAddress"

    companion object {
        /** What Plain keeps for a country that a person typed or a form sent: its two letters where Plain knows it ("usa" is "US"), else the text. */
        fun countryCode(typed: String, words: PhoneWords): String = typed.swiftSpacesTrimmed().let { Regions.countryCode(it, words) ?: it }

        /** The country's name for Settings, in the person's language. */
        fun countryName(stored: String, words: PhoneWords): String = Regions.countryName(stored, words)
    }
}
