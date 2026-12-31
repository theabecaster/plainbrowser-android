package com.plainbrowser.core.browsercore

/**
 * Decides what each field of a form asks for. Two signs, in this order:
 *
 * 1. The site's own `autocomplete` token (the HTML standard's names). It wins.
 * 2. Words in the field's name, id, label, placeholder and accessibility label, in English and the common European languages, the way Chromium's
 *    and Firefox's heuristics read them. The lists of words are Plain's own, written after the approach of those projects, not from their code.
 *
 * The form must back a guess from words: card fields need a card number beside them, and contact fields need two more (Chromium's rule of three
 * fields). So a search box named "name" or a coupon field named "code" is never offered a fill. An email field is enough alone.
 *
 * Called off the main thread.
 */
object AutoFillClassifier {
    /** One match for each field that asks for something Plain knows, by the field's `index`. */
    fun classify(fields: List<AutoFillField>): Map<Int, AutoFillMatch> {
        val matches = LinkedHashMap<Int, AutoFillMatch>()
        for (field in fields) {
            if (!isCandidate(field)) continue
            when (val said = declared(field)) {
                is Declared.Kind -> {
                    // A field whose own words say "security code" is one, whatever its token says: a page can't have a code filled, or kept, by calling
                    // its field a name.
                    val isCode = said.kind == AutoFillKind.CardCode || saysSecurityCode(field)
                    matches[field.index] = AutoFillMatch(if (isCode) AutoFillKind.CardCode else said.kind, isDeclared = true, section = said.section)
                }
                // The site said what it is, and it is nothing Plain fills (a password, a one-time code, a birthday): words don't change that.
                Declared.Other -> continue
                Declared.Nothing -> guessed(field)?.let { matches[field.index] = AutoFillMatch(it, isDeclared = false) }
            }
        }
        fixNames(matches, fields)
        dropUnbackedGuesses(matches, fields)
        describeCardFields(matches, fields)
        return matches
    }

    // Which fields count

    private val skippedTypes = setOf(
        "hidden", "password", "submit", "button", "reset", "image", "file", "checkbox", "radio", "range", "color", "search", "date", "datetime-local",
        "time", "week", "url",
    )

    private fun isCandidate(field: AutoFillField): Boolean = when (field.tag) {
        "input" -> field.type !in skippedTypes
        "select", "textarea" -> true
        else -> false
    }

    // The autocomplete attribute

    private sealed interface Declared {
        class Kind(val kind: AutoFillKind, val section: String) : Declared

        /** A token that Plain does not fill. */
        data object Other : Declared

        /**
         * Nothing useful: missing, `on`, `off`, or no token of the standard. Sites set `off` on address and card fields to stop the browser's own list of
         * past entries. Chromium and Safari still offer AutoFill there, and so does Plain.
         */
        data object Nothing : Declared
    }

    private val tokens = mapOf(
        "name" to AutoFillKind.Name, "given-name" to AutoFillKind.GivenName, "additional-name" to AutoFillKind.MiddleName,
        "family-name" to AutoFillKind.FamilyName, "organization" to AutoFillKind.Organization, "email" to AutoFillKind.Email,
        "tel" to AutoFillKind.Phone, "tel-national" to AutoFillKind.Phone, "street-address" to AutoFillKind.Street,
        "address-line1" to AutoFillKind.Line1, "address-line2" to AutoFillKind.Line2, "address-line3" to AutoFillKind.Line3,
        "address-level2" to AutoFillKind.City, "address-level1" to AutoFillKind.State, "postal-code" to AutoFillKind.PostalCode,
        "country" to AutoFillKind.Country, "country-name" to AutoFillKind.Country, "cc-name" to AutoFillKind.CardName,
        "cc-given-name" to AutoFillKind.CardGivenName, "cc-family-name" to AutoFillKind.CardFamilyName, "cc-number" to AutoFillKind.CardNumber,
        "cc-exp" to AutoFillKind.CardExpiry, "cc-exp-month" to AutoFillKind.CardExpiryMonth, "cc-exp-year" to AutoFillKind.CardExpiryYear,
        "cc-csc" to AutoFillKind.CardCode, "cc-type" to AutoFillKind.CardType,
    )

    /** The standard's other names, recognized so that their fields are left alone. */
    private val otherTokens = setOf(
        "honorific-prefix", "honorific-suffix", "nickname", "username", "new-password", "current-password", "one-time-code", "organization-title",
        "address-level3", "address-level4", "cc-additional-name", "transaction-currency", "transaction-amount", "language", "bday", "bday-day",
        "bday-month", "bday-year", "sex", "url", "photo", "tel-country-code", "tel-area-code", "tel-local", "tel-local-prefix", "tel-local-suffix",
        "tel-extension", "impp", "webauthn",
    )

    private fun declared(field: AutoFillField): Declared {
        var section = ""
        var hint = ""
        for (token in field.autocomplete.swiftLowercase().splitToWords()) {
            val kind = tokens[token]
            when {
                token.beginsWith("section-") -> section = token
                token == "shipping" || token == "billing" -> hint = token
                kind != null -> return Declared.Kind(kind, listOf(section, hint).filter { it.isNotEmpty() }.joinToString(" "))
                token in otherTokens -> return Declared.Other
            }
        }
        return Declared.Nothing
    }

    // Words

    /**
     * In small letters, with every run of punctuation as one space and `camelCase` split, so that a rule can ask for a whole word: "billingZipCode",
     * "billing_zip-code" and "billing[zip][code]" all read " billing zip code ".
     */
    internal fun normalized(text: String): String {
        val out = StringBuilder(text.length + 8)
        var isAfterSmall = false
        for (character in text.characters()) {
            val point = character.codePointAt(0)
            if (isSwiftLetter(point) || isSwiftNumber(point)) {
                if (isAfterSmall && isSwiftUppercase(character)) out.append(' ')
                out.append(character.swiftLowercase())
                isAfterSmall = isSwiftLowercase(character)
            } else {
                if (!out.endsWith(' ')) out.append(' ')
                isAfterSmall = false
            }
        }
        return " " + out.toString().swiftSpacesTrimmed().withoutAccents() + " "
    }

    /**
     * The words of one kind. A word with spaces around it must stand alone; without them it may be a part of a longer one ("cardnumber" in
     * "txtcardnumber1").
     *
     * @property unless with any of these in the same text the rule does not apply.
     */
    private class Rule(val kind: AutoFillKind, val words: List<String>, val unless: List<String> = emptyList()) {
        fun names(text: String) = words.any(text::hasPiece)
        fun isRuledOut(text: String) = unless.any(text::hasPiece)
    }

    /**
     * In order: the first rule that fits names the field, so the narrow kinds come first ("name on card" before "name", "address line 2" before
     * "address"). Last of all "address" alone: sites put it before the names of a whole form ("shipping_address_first_name", "enterAddressCity"), so it
     * names a field only when no narrower word did.
     */
    private val rules = listOf(
        Rule(
            AutoFillKind.CardCode,
            words = listOf(
                "cvc", "cvv", "csc", "cvn", "cid ", "cv2", "security code", "securitycode", "card code", "cardcode", "verification code",
                "verification number", "verification value", "card verification", "sicherheitscode", "kartenprufnummer", "prufziffer",
                "prufnummer", "cryptogramme", "code de securite", "codigo de seguridad", "codice di sicurezza", "codigo de seguranca",
                "beveiligingscode",
            ),
            unless = listOf(
                "postal", "zip", "sms", "otp", "promo", "coupon", "discount", "voucher", "gift",
            ),
        ),
        Rule(
            AutoFillKind.CardNumber,
            words = listOf(
                "card number", "cardnumber", "card no ", "cardno ", "card num ", "cardnum", "cc number", "ccnumber", "cc num", "ccnum",
                "cc no ", "ccno ", "credit card", "creditcard", "debit card", "debitcard", " pan ", "card nr", "cardnr", "kartennummer",
                "kreditkartennummer", "kreditkarte", "numero de carte", "numero de la carte", "numero carte", "numero de tarjeta",
                "numero de la tarjeta", "numero tarjeta", "numero di carta", "numero della carta", "numero carta", "numero do cartao",
                "numero cartao", "kaartnummer", "kortnummer",
            ),
            unless = listOf(
                "gift", "loyalty", "member", "reward", "store card", "library", "name", "holder", "expir", "type", "id card", "last 4",
                "last four",
            ),
        ),
        Rule(
            AutoFillKind.CardName,
            words = listOf(
                "name on card", "nameoncard", "card name", "cardname", "cardholder", "card holder", "cc name", "ccname", "holder name",
                "holdername", "card owner", "name as it appears", "name on the card", "karteninhaber", "titulaire", "nom sur la carte",
                "titular", "nombre en la tarjeta", "nome sulla carta", "intestatario", "nome no cartao", "naam op kaart", "kaarthouder",
            ),
        ),
        Rule(
            AutoFillKind.CardExpiryMonth,
            words = listOf(
                "exp month", "expmonth", "expiry month", "expirymonth", "expiration month", "expirationmonth", "exp mm", "expmm", "exp mo ",
                "expmo ", "cc month", "ccmonth", "card month", "cardmonth", "expire month", "month of expir", "ablaufmonat", "gultig monat",
                "mois d expiration", "mes de vencimiento", "mes de caducidad", "mese di scadenza", "mes de validade", "vervalmaand",
            ),
        ),
        Rule(
            AutoFillKind.CardExpiryYear,
            words = listOf(
                "exp year", "expyear", "expiry year", "expiryyear", "expiration year", "expirationyear", "exp yy", "expyy", "exp yr", "expyr",
                "cc year", "ccyear", "card year", "cardyear", "expire year", "year of expir", "ablaufjahr", "gultig jahr",
                "annee d expiration", "ano de vencimiento", "ano de caducidad", "anno di scadenza", "ano de validade", "vervaljaar",
            ),
        ),
        Rule(
            AutoFillKind.CardExpiry,
            words = listOf(
                "expir", "exp date", "expdate", "cc exp", "ccexp", "card exp", "cardexp", " exp ", "valid thru", "valid through",
                "valid until", "good thru", " mm yy ", " mm aa ", " mm jj ", " mmyy ", "ablaufdatum", "gultig bis", "date d expiration",
                "vencimiento", "caducidad", "scadenza", "validade", "vervaldatum", "geldig tot",
            ),
            unless = listOf(
                "passport", "license", "licence", "visa expir", "id expir", "document", "birth", "geburt", " dob ", "naissance", "nacimiento",
                "nascita",
            ),
        ),
        Rule(
            AutoFillKind.CardType,
            words = listOf(
                "card type", "cardtype", "cc type", "cctype", "card brand", "cardbrand", "kartentyp",
            ),
        ),
        Rule(
            AutoFillKind.Email,
            words = listOf(
                "email", "e mail", " mail ", "courriel", "correo", "posta elettronica",
            ),
        ),
        Rule(
            AutoFillKind.Phone,
            words = listOf(
                "phone", " tel ", "mobile", "cell ", "telefon", "telephone", "telefono", "telefone", "celular", "movil", "handy", "portable",
                "gsm", "contact number", "contactnumber", "mobiel", "cellulare",
            ),
            unless = listOf(
                "country code", "countrycode", "area code", "areacode", "extension", " ext ", "prefix",
            ),
        ),
        Rule(
            AutoFillKind.PostalCode,
            words = listOf(
                " zip ", "zipcode", "zip code", "postal", "postcode", "post code", " plz ", "postleitzahl", "code postal", "codigo postal",
                " cap ", " cep ", "postnummer", " pin code ", "pincode", "eircode",
            ),
        ),
        Rule(
            AutoFillKind.Country,
            words = listOf(
                "country", " land ", "pays", " pais ", "paese", "nazione", "nation", "country region", "countryregion",
            ),
            unless = listOf(
                "code", "phone", "calling", "dial",
            ),
        ),
        Rule(
            AutoFillKind.State,
            words = listOf(
                "state", "province", "region", "county", "prefecture", "bundesland", "provincia", "estado", "departement", "provincie",
                "canton", " kanton ", "administrative area", "administrativearea", "address level1", "addresslevel1",
            ),
            unless = listOf(
                "united states", "country", "real estate", "statement",
            ),
        ),
        Rule(
            AutoFillKind.City,
            words = listOf(
                "city", "town", "suburb", "locality", " ort ", "stadt", "ville", "ciudad", "localidad", "poblacion", "citta", "comune",
                "cidade", "localidade", "woonplaats", "plaats", "municipality", "address level2", "addresslevel2",
            ),
            unless = listOf(
                "capacity", "velocity", "ethnicity", "opacity",
            ),
        ),
        Rule(
            AutoFillKind.Line2,
            words = listOf(
                "address line 2", "address line2", "addressline2", "address 2", "address2", "addr 2", "addr2", "line 2", "line2", "street 2",
                "street2", "apartment", " apt ", "suite", " unit ", "apt suite", "address complement", "complement", "adresszusatz", "zusatz",
                "complemento", "appartement", "toevoeging", "building", "floor", "address second", "second line",
            ),
        ),
        Rule(
            AutoFillKind.Line3,
            words = listOf(
                "address line 3", "address line3", "addressline3", "address 3", "address3", "line 3", "line3",
            ),
        ),
        Rule(
            AutoFillKind.Line1,
            words = listOf(
                "address line 1", "address line1", "addressline1", "address 1", "address1", "addr 1", "addr1", "line 1", "line1", "street 1",
                "street1", "street address", "streetaddress", "street", "strasse", "straße", "straat", "calle", " rue ", " via ",
                "house number", "hausnummer",
            ),
            unless = listOf(
                "email", "e mail", " mail ", " ip ", "web", "url", "mac address", "wallet",
            ),
        ),
        Rule(
            AutoFillKind.Organization,
            words = listOf(
                "company", "organization", "organisation", "business name", "businessname", "firma", "unternehmen", "societe", "entreprise",
                "empresa", "azienda", "bedrijf",
            ),
        ),
        Rule(
            AutoFillKind.GivenName,
            words = listOf(
                "first name", "firstname", "fname", "given name", "givenname", "forename", "vorname", "prenom", "nombre", " nome ",
                "primeiro nome", "voornaam", "first", "given",
            ),
            unless = listOf(
                "last", "user", "apellido", "cognome",
            ),
        ),
        Rule(
            AutoFillKind.FamilyName,
            words = listOf(
                "last name", "lastname", "lname", "family name", "familyname", "surname", "nachname", "familienname", "nom de famille",
                "apellido", "cognome", "sobrenome", "ultimo nome", "achternaam", "last", "family",
            ),
            unless = listOf(
                "user",
            ),
        ),
        Rule(
            AutoFillKind.MiddleName,
            words = listOf(
                "middle name", "middlename", "mname", "middle initial", "middleinitial", " mi ", "additional name", "zweiter vorname",
                "segundo nombre",
            ),
        ),
        Rule(
            AutoFillKind.Name,
            words = listOf(
                "full name", "fullname", "your name", "yourname", "recipient", "contact name", "contactname", "customer name", "customername",
                " name ", " nom ", "nombre completo", "nome completo", " naam ", "vollstandiger name",
            ),
            unless = listOf(
                "user", "login", "company", "business", "organization", "organisation", "nick", "display", "screen", "account", "file",
                "domain", "host", "project", "team", "pet", "school", "bank", "product", "item", "list", "group", "street", "city", "event",
                "gift message",
            ),
        ),
        Rule(
            AutoFillKind.Line1,
            words = listOf(
                "address", "adresse", "direccion", "indirizzo", "endereco", " adres ", "anschrift", "domicilio",
            ),
            unless = listOf(
                "email", "e mail", " mail ", " ip ", "web", "url", "mac address", "wallet", "bitcoin",
            ),
        ),
    )

    /**
     * Whether the field's name, id, label or placeholder names the security code of a card. Any of the words is enough, without the exceptions of a
     * guess ("postal", "promo"): a label that reads "Security code (not postal code)" must not talk its way out. To be wrong here only costs a fill.
     */
    private fun saysSecurityCode(field: AutoFillField): Boolean = texts(field).any(rules.first { it.kind == AutoFillKind.CardCode }::names)

    /** The name and the id are the strongest words, because a developer wrote them for this field; then its label and what else a person reads. */
    private fun texts(field: AutoFillField): List<String> =
        listOf(field.name, field.id, field.label, field.ariaLabel, field.placeholder).filter { it.isNotEmpty() }.map(::normalized)

    private val expiryPlaceholders = setOf("mm/yy", "mm/yyyy", "mm/aa", "mm/jj", "mm-yy", "mmyy")

    private fun guessed(field: AutoFillField): AutoFillKind? {
        if (field.type == "month") return AutoFillKind.CardExpiry
        for (text in texts(field)) {
            for (rule in rules) {
                if (!rule.names(text)) continue
                // A list named "countryCode" has countries; a text field with that name is a phone's.
                val isCountryList = rule.kind == AutoFillKind.Country && field.tag == "select"
                if (!isCountryList && rule.isRuledOut(text)) continue
                fitted(rule.kind, field)?.let { return it }
            }
        }
        if (field.type == "email") return AutoFillKind.Email
        // A placeholder that shows the shape of a card number or an expiry.
        val placeholder = field.placeholder.swiftLowercase().withoutWhitespace()
        if (placeholder in expiryPlaceholders) return AutoFillKind.CardExpiry
        if (placeholder.length >= 15 && placeholder.all { it in "0123456789x•·*-" }) return AutoFillKind.CardNumber
        return null
    }

    /** A kind that the words named, checked against the control: a list can't take a card number, and a field for an email is no street. */
    private fun fitted(kind: AutoFillKind, field: AutoFillField): AutoFillKind? = when {
        field.tag == "select" -> when (kind) {
            AutoFillKind.CardExpiryMonth, AutoFillKind.CardExpiryYear, AutoFillKind.CardType, AutoFillKind.Country, AutoFillKind.State, AutoFillKind.City,
            -> kind
            // "Expiration" on a list is its month or its year, and the options tell which.
            AutoFillKind.CardExpiry -> if (listHoldsYears(field)) AutoFillKind.CardExpiryYear else AutoFillKind.CardExpiryMonth
            else -> null
        }
        field.tag == "textarea" -> if (kind == AutoFillKind.Line1 || kind == AutoFillKind.Street) AutoFillKind.Street else null
        field.type == "email" -> if (kind == AutoFillKind.Email) kind else null
        field.type == "number" -> if (kind in noNumbers) null else kind
        else -> kind
    }

    private val noNumbers = setOf(AutoFillKind.Name, AutoFillKind.GivenName, AutoFillKind.FamilyName, AutoFillKind.City, AutoFillKind.Email)

    /** Years, not months: the numbers of the options go past 12 ("2029", or "29"). A list of the names of months, or of 1 to 12, is months. */
    private fun listHoldsYears(field: AutoFillField): Boolean = field.options.count { option ->
        val digits = option.numbersOnly()
        digits.characterCount() <= 4 && (swiftInt(digits) ?: 0) > 12
    } >= 3

    // The form backs the guess

    private fun dropUnbackedGuesses(matches: MutableMap<Int, AutoFillMatch>, fields: List<AutoFillField>) {
        val hasNumber = matches.values.any { it.kind == AutoFillKind.CardNumber }
        // The frame of a payment provider holds one field of the card, the expiry alone or the code alone. There the frame itself is the sign, and it
        // has almost nothing else in it.
        val isTinyForm = fields.count(::isCandidate) <= FixedChoices.autoFillCardFrameFields
        val contactKinds = matches.values.map { it.kind }.filter { it.isContact }.map(::merged).toSet().size
        matches.values.removeAll { match ->
            when {
                match.isDeclared -> false
                match.kind.isCard -> !hasNumber && !isTinyForm
                // The ZIP of the bill beside a card: a payment form asks for it and for nothing else.
                match.kind == AutoFillKind.PostalCode && hasNumber -> false
                else -> match.kind != AutoFillKind.Email && contactKinds < FixedChoices.autoFillContactFieldsNeeded
            }
        }
    }

    /** Kinds that are one sign together: three lines of an address are not three signs of one. */
    private fun merged(kind: AutoFillKind): AutoFillKind = when (kind) {
        AutoFillKind.Line1, AutoFillKind.Line2, AutoFillKind.Line3, AutoFillKind.Street -> AutoFillKind.Line1
        AutoFillKind.GivenName, AutoFillKind.FamilyName, AutoFillKind.MiddleName, AutoFillKind.Name -> AutoFillKind.Name
        else -> kind
    }

    /** A plain "name" field right before or after the card number, in a form with no other contact field around it, is the name on the card. */
    private fun fixNames(matches: MutableMap<Int, AutoFillMatch>, fields: List<AutoFillField>) {
        val ordered = fields.map { it.index }.filter { it in matches }
        for ((place, index) in ordered.withIndex()) {
            val match = matches.getValue(index)
            if (match.kind != AutoFillKind.Name || match.isDeclared) continue
            val neighbours = listOfNotNull(ordered.getOrNull(place - 1), ordered.getOrNull(place + 1)).map { matches.getValue(it).kind }
            if (AutoFillKind.CardNumber !in neighbours) continue
            val hasContact = matches.values.any { it.kind.isContact && it.kind != AutoFillKind.Name }
            if (!hasContact || neighbours.all { it.isCard }) matches[index] = AutoFillMatch(AutoFillKind.CardName, isDeclared = false)
        }
    }

    // How the fields of a card are written

    private fun describeCardFields(matches: MutableMap<Int, AutoFillMatch>, fields: List<AutoFillField>) {
        val byIndex = fields.asReversed().associateBy { it.index }
        for (entry in matches) {
            val field = byIndex.getValue(entry.key)
            when (entry.value.kind) {
                AutoFillKind.CardExpiry -> entry.setValue(entry.value.copy(expiryFormat = expiryFormat(field)))
                AutoFillKind.CardExpiryYear -> entry.setValue(entry.value.copy(isTwoDigitYear = isYearOfTwoDigits(field)))
                else -> {}
            }
        }
        // A number that is split over fields: a run of number fields next to each other, each a short one.
        val run = ArrayList<Int>()
        fun close() {
            if (run.size in 2..5) {
                run.forEachIndexed { part, index ->
                    val length = checkNotNull(byIndex.getValue(index).maxLength)
                    matches[index] = matches.getValue(index).copy(numberPart = AutoFillMatch.NumberPart(part, length))
                }
            }
            run.clear()
        }
        for (field in fields) {
            val isShort = byIndex.getValue(field.index).maxLength.let { it != null && it <= 7 }
            if (isShort && matches[field.index]?.kind == AutoFillKind.CardNumber) run += field.index else close()
        }
        close()
    }

    private val fourDigitYears = listOf("yyyy", "aaaa", "jjjj")

    internal fun expiryFormat(field: AutoFillField): CardExpiryFormat {
        if (field.type == "month") return CardExpiryFormat.IsoMonth
        val hint = "${field.placeholder} ${field.label} ${field.ariaLabel}".swiftLowercase().withoutWhitespace()
        val hasFourDigits = fourDigitYears.any(hint::hasPiece)
        val hasSeparator = listOf("/", "-", ".").any { sign -> listOf("yy", "aa", "jj").any { hint.hasPiece("mm$sign$it") } }
        when (field.maxLength) {
            4 -> return CardExpiryFormat.MonthYear2
            5 -> return CardExpiryFormat.MonthSlashYear2
            6 -> if (!hasSeparator) return CardExpiryFormat.MonthYear4
            7 -> if (hasFourDigits || !hasSeparator) return CardExpiryFormat.MonthSlashYear4
        }
        return when {
            hasFourDigits -> if (hasSeparator || !hint.hasPiece("mmyyyy")) CardExpiryFormat.MonthSlashYear4 else CardExpiryFormat.MonthYear4
            hint.hasPiece("mmyy") && !hasSeparator -> CardExpiryFormat.MonthYear2
            // The form that nearly every card field takes; one that formats while a person types accepts it too.
            else -> CardExpiryFormat.MonthSlashYear2
        }
    }

    private fun isYearOfTwoDigits(field: AutoFillField): Boolean {
        if (field.tag == "select") {
            // The options say it: "29" or "2029".
            val lengths = field.options.map { it.numbersOnly().characterCount() }
            return lengths.count { it == 2 } > lengths.count { it == 4 }
        }
        field.maxLength?.let { return it == 2 }
        val hint = "${field.placeholder} ${field.label}".swiftLowercase().withoutWhitespace()
        if (fourDigitYears.any(hint::hasPiece)) return false
        return hint == "yy" || hint == "aa" || hint == "jj" || hint.endsWith("(yy)")
    }
}
