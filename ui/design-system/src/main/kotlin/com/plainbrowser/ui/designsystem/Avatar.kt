package com.plainbrowser.ui.designsystem

import java.util.UUID

/** The wash behind the initial of a person with no picture: the same person has the same one on every phone, Android and iPhone. */
fun Palette.avatarWash(account: UUID): PlainColor {
    fun byte(number: Long, fromTheEnd: Int) = (number ushr (8 * fromTheEnd) and 0xFF).toInt()
    // Bytes 15, 14 and 7 of the sixteen, as they are written.
    val sum = byte(account.leastSignificantBits, 0) + byte(account.leastSignificantBits, 1) + byte(account.mostSignificantBits, 0)
    return avatarWashes[sum % avatarWashes.size]
}
