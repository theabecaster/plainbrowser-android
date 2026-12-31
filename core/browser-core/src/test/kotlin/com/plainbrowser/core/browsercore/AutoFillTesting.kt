package com.plainbrowser.core.browsercore

import java.time.YearMonth

// What the suites of AutoFill share.

/** A phone in English, with the names of Apple's list, which the iPhone's tests ran with. */
internal val englishWords = PhoneWords(
    months = CardNumber.englishMonths, shortMonths = CardNumber.englishMonths.map { it.take(3) }, regionName = RegionNames.english::get,
)

/** The month of the iPhone's vectors and of our own cases. */
internal val december2026: YearMonth = YearMonth.of(2026, 12)

internal fun formOf(vararg fields: AutoFillField) = AutoFillForm(fields.toList())

internal fun AutoFillForm.captures() = AutoFillCapture.captures(this, englishWords)

internal fun List<AutoFillCapture>.card(): PaymentCard = need(firstNotNullOfOrNull { (it as? AutoFillCapture.Card)?.card })

internal fun List<AutoFillCapture>.address(): AutoFillAddress = need(firstNotNullOfOrNull { (it as? AutoFillCapture.Address)?.address })
