package com.plainbrowser.core.browsercore

import java.time.YearMonth
import java.util.UUID

/** What AutoFill says, and when it offers to save. In one place, so that the bar, the toasts and Settings agree. */
object AutoFillRules {
    // The offer to save

    /**
     * What Plain remembers of an offer for the rest of the launch, so that the same details are offered once. Nothing that the number of a card could be
     * worked out from: brand, last four digits and expiry only.
     */
    fun key(capture: AutoFillCapture): String = when (capture) {
        is AutoFillCapture.Card -> with(capture.card) { "card/${brand.id}/$lastFour/$expiryMonth/$expiryYear" }
        is AutoFillCapture.Address -> with(capture.address) {
            "address/${line1.swiftLowercase().lettersAndNumbers()}/${postalCode.swiftLowercase().lettersAndNumbers()}"
        }
    }

    sealed interface SaveDecision {
        /** Nothing to ask: saved already, asked already this launch, no place to keep it, or the person has let these offers pass. */
        data object No : SaveDecision

        /** @property replacing the saved card that these details renew (the same brand and last four digits, another expiry): it is saved in its place. */
        data class Offer(val replacing: UUID? = null) : SaveDecision
    }

    /**
     * @param passed how many offers of this kind in a row the person let pass.
     * @param asked the keys that were offered this launch.
     */
    fun saveDecision(
        capture: AutoFillCapture,
        addresses: List<AutoFillAddress>,
        cards: List<PaymentCardSummary>,
        canKeepCards: Boolean,
        passed: Int,
        asked: Set<String>,
        today: YearMonth,
    ): SaveDecision {
        if (passed >= FixedChoices.autoFillSaveOffersBeforeQuiet || key(capture) in asked) return SaveDecision.No
        return when (capture) {
            is AutoFillCapture.Card -> {
                val card = capture.card.summary
                val same = cards.filter { it.brand == card.brand && it.lastFour == card.lastFour }
                when {
                    !canKeepCards || !capture.card.isValid || card.isExpired(today) -> SaveDecision.No
                    same.any { it.expiryMonth == card.expiryMonth && it.expiryYear == card.expiryYear } -> SaveDecision.No
                    same.isNotEmpty() -> SaveDecision.Offer(same.first().id)
                    cards.size < FixedChoices.autoFillCardLimit -> SaveDecision.Offer()
                    else -> SaveDecision.No
                }
            }
            is AutoFillCapture.Address -> {
                val isNew = !capture.address.isEmpty && addresses.none { it.matches(capture.address) }
                if (isNew && addresses.size < FixedChoices.autoFillAddressLimit) SaveDecision.Offer() else SaveDecision.No
            }
        }
    }

    /** The question of the toast; its button is [saveButton]. */
    fun saveQuestion(capture: AutoFillCapture): Localized = when (capture) {
        is AutoFillCapture.Card -> Localized("Save %@?", capture.card.summary.title)
        is AutoFillCapture.Address -> Localized("Save this address?")
    }

    /** One question for everything that a sent form held: the card and the address of a checkout are one decision, not two toasts. */
    fun saveQuestion(captures: List<AutoFillCapture>): Localized? {
        val card = captures.firstNotNullOfOrNull { (it as? AutoFillCapture.Card)?.card }
        if (card != null && captures.any { it is AutoFillCapture.Address }) return Localized("Save %@ and this address?", card.summary.title)
        return captures.firstOrNull()?.let(::saveQuestion)
    }

    val saveButton = Localized("Save")

    /** After Save: where it went, since nothing else on the screen shows it. */
    val savedMessage = Localized("Saved to AutoFill")
    val saveFailedMessage = Localized("Couldn’t save. Try again in Settings.")

    // The bar of suggestions

    /** What the system's sheet for face, finger or passcode says for a card. */
    fun fillReason(card: PaymentCardSummary): Localized = Localized("Fill %@", card.title)

    /** And for opening a card in Settings. */
    fun showReason(card: PaymentCardSummary): Localized = Localized("Show %@", card.title)

    /** The words of a card's suggestion for the screen reader. Each case is a sentence of its own: Spanish has "card" and a brand in other places. */
    fun cardLabel(card: PaymentCardSummary, site: String?): Localized {
        val digits = card.lastFour.characters().joinToString(" ")
        val brand = card.brand.brandName
        return when {
            card.brand == CardBrand.Unknown && site == null -> Localized("Fill Card ending in %@", digits)
            card.brand == CardBrand.Unknown -> Localized("Fill Card ending in %@, on %@", digits, site.orEmpty())
            site == null -> Localized("Fill %@ ending in %@", brand, digits)
            else -> Localized("Fill %@ ending in %@, on %@", brand, digits, site)
        }
    }

    /** @param detail the street that tells two addresses under one name apart. */
    fun addressLabel(address: AutoFillAddress, detail: String? = null): Localized =
        if (detail == null) Localized("Fill address, %@", address.title) else Localized("Fill address, %@, %@", address.title, detail)

    val scanCardTitle = Localized("Scan Card")
    val addCardTitle = Localized("Add Card")

    /** Nobody could be confirmed: face, finger and passcode all failed. */
    val notConfirmedMessage = Localized("Couldn’t confirm it’s you. Card not filled.")

    /** The card is gone from where the phone keeps it. */
    val cardGoneMessage = Localized("This card is no longer saved.")

    /** The page changed under the suggestion. */
    val nothingFilledMessage = Localized("Nothing to fill here.")

    // Settings

    val settingsTitle = Localized("AutoFill")

    /** The value of the row in Settings: what is saved, or null when there is nothing to say. */
    fun settingsValue(addresses: Int, cards: Int): Localized? = when {
        addresses > 0 && cards > 0 -> Localized("%lld addresses, %lld cards", addresses, cards)
        addresses > 0 -> Localized("%lld addresses", addresses)
        cards > 0 -> Localized("%lld cards", cards)
        else -> null
    }

    /**
     * The one line that Settings > AutoFill shows, and only on a phone without a passcode, where no card can be saved and the person can change that. No
     * other text explains AutoFill.
     */
    val noPasscodeLine = Localized("Set a passcode to save cards.")
}
