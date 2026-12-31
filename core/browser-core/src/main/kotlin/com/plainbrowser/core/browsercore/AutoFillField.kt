package com.plainbrowser.core.browsercore

/** What one field of a form asks for. The contact kinds make an address, the card kinds a payment card; a field is one or neither, never both. */
enum class AutoFillKind(val isCard: Boolean = false) {
    Name, GivenName, MiddleName, FamilyName, Organization, Email, Phone,

    /** The whole street address in one field (a `textarea`, or `street-address`). */
    Street,
    Line1, Line2, Line3, City, State, PostalCode, Country,

    CardNumber(true), CardName(true), CardGivenName(true), CardFamilyName(true),

    /** Month and year in one field. */
    CardExpiry(true),
    CardExpiryMonth(true), CardExpiryYear(true),

    /** The security code (CVC, CVV). It is recognized so that Plain never fills it and never saves it. */
    CardCode(true),
    CardType(true),
    ;

    val isContact: Boolean get() = !isCard
}

/** The two things that Plain fills. */
enum class AutoFillGroup { Address, Card }

/**
 * One field of a form as the page's script describes it: what the site wrote about it.
 *
 * @property index its place in the snapshot: the script fills by this number.
 * @property tag `input`, `select` or `textarea`.
 * @property type the `type` of an input in small letters, "text" when there is none.
 * @property label the text of its `<label>`, or the text right before it.
 * @property options the values and texts of a select's first few options.
 * @property isVisible on the screen for a person: laid out, not transparent, not tiny, not pushed off the page.
 * @property isEditable neither disabled nor read-only.
 * @property value what the person typed: only in a form that was sent, and never written to a log.
 */
data class AutoFillField(
    val index: Int,
    val tag: String = "input",
    val type: String = "text",
    val autocomplete: String = "",
    val name: String = "",
    val id: String = "",
    val label: String = "",
    val placeholder: String = "",
    val ariaLabel: String = "",
    val maxLength: Int? = null,
    val options: List<String> = emptyList(),
    val optionCount: Int = 0,
    val isVisible: Boolean = true,
    val isEditable: Boolean = true,
    val isEmpty: Boolean = true,
    val value: String? = null,
) {
    override fun toString() = "AutoFillField($index, $tag, $type)"

    companion object {
        /**
         * Reads the script's report, a JSON object as Kotlin has it. A page writes these attributes and can make them any size, so every text is cut to
         * `autoFillTextLimit`. Null for anything that is no field.
         */
        fun of(report: Map<String, Any?>, index: Int): AutoFillField? {
            fun cut(text: String) = text.firstCharacters(FixedChoices.autoFillTextLimit)
            fun text(key: String) = cut(report[key] as? String ?: "")
            fun whole(key: String) = (report[key] as? Number)?.toDouble()?.let { if (it == it.toInt().toDouble()) it.toInt() else null }
            fun on(key: String, otherwise: Boolean) = report[key] as? Boolean ?: otherwise
            val tag = text("tag").swiftLowercase()
            if (tag != "input" && tag != "select" && tag != "textarea") return null
            val options = (report["opts"] as? List<*>)?.takeIf { all -> all.all { it is String } }.orEmpty()
            return AutoFillField(
                index = index,
                tag = tag,
                type = text("type").swiftLowercase().ifEmpty { "text" },
                autocomplete = text("ac"),
                name = text("name"),
                id = text("id"),
                label = text("label"),
                placeholder = text("ph"),
                ariaLabel = text("aria"),
                maxLength = whole("max")?.takeIf { it in 1..999 },
                options = options.take(FixedChoices.autoFillOptionsRead).map { cut(it as String) },
                optionCount = whole("optCount") ?: 0,
                // A field that doesn't say so is not seen and not free to edit.
                isVisible = on("vis", otherwise = false),
                isEditable = on("edit", otherwise = false),
                isEmpty = on("empty", otherwise = true),
                value = (report["val"] as? String)?.let(::cut),
            )
        }
    }
}

/** How a card's expiry is written in one field. */
enum class CardExpiryFormat {
    /** 03/29 */
    MonthSlashYear2,

    /** 03/2029 */
    MonthSlashYear4,

    /** 0329 */
    MonthYear2,

    /** 032029 */
    MonthYear4,

    /** 2029-03, for `<input type="month">` */
    IsoMonth,
}

/**
 * What the classifier decided about one field.
 *
 * @property isDeclared the site named the kind itself (`autocomplete`), so it needs no second sign.
 * @property section the section that the site put the field in (`section-*`, `shipping`, `billing`); "" for none.
 * @property expiryFormat for a [AutoFillKind.CardExpiry].
 * @property isTwoDigitYear for a [AutoFillKind.CardExpiryYear]: two digits, not four.
 * @property numberPart for a card number that is split over several fields.
 */
data class AutoFillMatch(
    val kind: AutoFillKind,
    val isDeclared: Boolean,
    val section: String = "",
    val expiryFormat: CardExpiryFormat? = null,
    val isTwoDigitYear: Boolean = false,
    val numberPart: NumberPart? = null,
) {
    override fun toString() = "AutoFillMatch"

    /** Which part of the number the field takes, and how many digits. */
    data class NumberPart(val index: Int, val length: Int)
}
