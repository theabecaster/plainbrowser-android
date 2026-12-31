package com.plainbrowser.core.browsercore

/**
 * The items hidden on each site with Hide Distracting Items: per site (a host without `www.`, as for every per-site choice) the CSS selectors
 * of what the person tapped away, in the order they hid them. Every page's start script carries these, so they stay small:
 * [FixedChoices.hiddenItemsPerSite], [FixedChoices.hiddenItemSelectorLimit] and [FixedChoices.hiddenItemsTotalLimit]. Past the last one, the
 * site changed longest ago is forgotten first.
 *
 * A value: each change answers with a new one.
 */
@ConsistentCopyVisibility
data class HiddenItemsChoices private constructor(
    /** Each site's selectors, the site changed longest ago first. */
    val sites: Map<String, List<String>>,
) {
    override fun toString() = "HiddenItemsChoices"

    constructor() : this(emptyMap())

    /** The sites, the one changed longest ago first. */
    val order: List<String> get() = sites.keys.toList()

    /** The order counts too: whoever watches the choices must hear of a change of it alone. */
    override fun equals(other: Any?): Boolean = other is HiddenItemsChoices && sites == other.sites && order == other.order
    override fun hashCode(): Int = sites.hashCode()

    /** How many items [site] has hidden. */
    fun count(site: String): Int = sites[site].orEmpty().count { it != UNLOCK_SCROLL }

    /** The stored size that the page scripts carry: sites and selectors, in UTF-8. */
    val bytes: Int get() = sites.entries.sumOf(::bytes)

    /** With [selectors] in place of [site]'s list, within the limits. An empty list forgets the site. */
    fun with(selectors: List<String>, site: String): HiddenItemsChoices {
        val kept = selectors.map { it.swiftTrimmed() }.distinct()
            .filter { it.isNotEmpty() && it.hasFewerCharactersThan(FixedChoices.hiddenItemSelectorLimit + 1) }
        val (marks, items) = kept.partition { it == UNLOCK_SCROLL }
        val changed = LinkedHashMap(sites)
        changed.remove(site)
        if (items.isEmpty()) return HiddenItemsChoices(changed)
        changed[site] = items.takeLast(FixedChoices.hiddenItemsPerSite) + marks
        var size = changed.entries.sumOf(::bytes)
        val oldest = changed.entries.iterator()
        while (size > FixedChoices.hiddenItemsTotalLimit) {
            val next = oldest.next()
            if (next.key == site) break
            size -= bytes(next)
            oldest.remove()
        }
        return HiddenItemsChoices(changed)
    }

    companion object {
        /**
         * Also lifts a scroll lock that the hidden item held: an overlay hidden while the page had stopped scrolling under it. Stored with the
         * selectors, but no selector and no item.
         */
        const val UNLOCK_SCROLL = "@unlock-scroll"

        /** What was stored. [order] has the site changed longest ago first; a site it leaves out comes after them. */
        fun of(sites: Map<String, List<String>>, order: List<String>): HiddenItemsChoices {
            val known = order.filter { it in sites }.distinct()
            return (known + (sites.keys - known.toSet()).sorted()).fold(HiddenItemsChoices()) { all, site -> all.with(sites.getValue(site), site) }
        }

        private fun bytes(entry: Map.Entry<String, List<String>>) =
            entry.key.toByteArray().size + entry.value.sumOf { it.toByteArray().size + 3 }
    }
}
