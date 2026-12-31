package com.plainbrowser.core.browsercore

import java.util.UUID

/** A profile's identity. Tabs, archived tabs and recently closed tabs carry it; the web engine names the profile's store with it. */
typealias ProfileID = UUID

/**
 * A profile: its own open tabs, archive, history, favorites, and cookies and website data. Everything else (settings, per-site choices,
 * private tabs, downloads) belongs to the app and is shared by every profile.
 *
 * There is always one: the first, "Personal". It can be renamed, never deleted.
 */
data class Profile(val id: ProfileID = UUID.randomUUID(), val name: String) {
    override fun toString() = "Profile"

    val isDefault: Boolean get() = id == defaultID

    companion object {
        /** The first profile's id. Fixed, and the same on the iPhone. */
        val defaultID: ProfileID = UUID(0, 1)

        /** The first profile's name, by its English text: the app looks the translation up and gives it to `TabStore`. */
        val personalName = Localized("Personal")

        /** The first profile, under its English name. */
        val personal: Profile = Profile(defaultID, personalName.english)

        /**
         * [name] as Plain keeps it: runs of white space folded to one space and trimmed, cut to `FixedChoices.profileNameLimit` characters.
         * Null when nothing is left.
         */
        fun cleanName(name: String): String? {
            val joined = name.splitToWords().joinToString(" ")
            return if (joined.isEmpty()) null else joined.firstCharacters(FixedChoices.profileNameLimit)
        }
    }
}
