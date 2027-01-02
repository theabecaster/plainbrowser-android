package com.plainbrowser.core.browsercore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The page appearance of every site, for all tabs (`PageAppearanceStore` and its private layer in the iPhone's engine). A private session sees the stored choices,
 * also when they change later; what is picked in it goes over them and is written nowhere. A site is a host without its `www.` and covers no other. Any thread.
 *
 * @param stored each site's own choice
 * @param default the one for all sites; null until somebody set it
 * @param store null forgets the site's own
 */
class SitePageAppearances(
    private val stored: () -> Map<String, PageAppearance>,
    private val default: () -> PageAppearance?,
    private val store: (site: String, pick: PageAppearance?) -> Unit,
    private val storeDefault: (PageAppearance) -> Unit,
) {
    /** Null: the site follows the default, whatever is stored for it. */
    private val privately = MutableStateFlow(emptyMap<String, PageAppearance?>())

    /** What is picked in the private session, for whoever shows a choice. The stored ones tell of themselves. */
    val private: StateFlow<Map<String, PageAppearance?>> = privately.asStateFlow()

    private class Made(val stored: Map<String, PageAppearance>, val default: PageAppearance?, val choices: PageAppearanceChoices)

    @Volatile private var made: Made? = null

    private class MadePrivately(val of: PageAppearanceChoices, val own: Map<String, PageAppearance?>, val choices: PageAppearanceChoices)

    private var madePrivately: MadePrivately? = null

    /** Asked for each state of a page: the many sites are copied once for each change. */
    fun choices(isPrivate: Boolean): PageAppearanceChoices {
        val stored = stored()
        val default = default()
        val regular = made?.takeIf { it.stored === stored && it.default == default }?.choices ?: PageAppearanceChoices(default, stored).also { made = Made(stored, default, it) }
        return if (isPrivate) privately(regular) else regular
    }

    private fun privately(regular: PageAppearanceChoices): PageAppearanceChoices = synchronized(this) {
        val own = privately.value
        if (own.isEmpty()) return regular
        madePrivately?.let { if (it.of === regular && it.own === own) return it.choices }
        val sites = HashMap(regular.sites)
        for ((site, pick) in own) if (pick == null) sites.remove(site) else sites[site] = pick
        PageAppearanceChoices(regular.defaultAppearance, sites).also { madePrivately = MadePrivately(regular, own, it) }
    }

    /** A pick on a page of [host], for its site alone. Nothing for a page without a host. */
    fun choose(pick: PageAppearance, host: String?, isPrivate: Boolean) {
        val site = SiteKey.site(host) ?: return
        if (!isPrivate) return store(site, choices(isPrivate = false).choose(pick, site).sites[site])
        synchronized(this) {
            val now = choices(isPrivate = true)
            // What it shows already is no choice of its own; anything else is one, also where it is what the default says.
            val isNone = pick == now.appearance(site) && !now.hasOwnChoice(site)
            privately.value += site to pick.takeUnless { isNone }
        }
    }

    /** What the site of [host] shows becomes the default, which is the answer; the site follows it from then on. Not from a private tab. */
    @IgnorableReturnValue
    fun useForAllSites(host: String?): PageAppearance? {
        val site = SiteKey.site(host) ?: return null
        val pick = choices(isPrivate = false).appearance(site)
        storeDefault(pick)
        store(site, null)
        return pick
    }

    /** At the end of the private session, and with Clear History and Data. */
    fun forgetPrivate() = synchronized(this) {
        privately.value = emptyMap()
        madePrivately = null
    }

    fun of(host: String?, isPrivate: Boolean): SiteAppearance {
        val site = SiteKey.site(host) ?: return SiteAppearance()
        val choices = choices(isPrivate)
        return SiteAppearance(choices.appearance(site), choices.hasOwnChoice(site), choices.defaultAppearance != null)
    }
}
