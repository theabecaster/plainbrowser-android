package com.plainbrowser.ui.shell

import android.content.Context
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.CookieBannersItem
import com.plainbrowser.core.browsercore.Localized
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageZoom
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.core.browsercore.storedText
import com.plainbrowser.platform.strings.R.plurals
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import java.text.NumberFormat

/** The words of a menu, so that its rules need no phone. */
internal interface MenuWords {
    fun text(id: Int, vararg arguments: Any): String
    fun count(id: Int, count: Int): String
    fun percent(whole: Int): String
    fun read(word: Localized): String

    class Of(private val context: Context) : MenuWords {
        override fun text(id: Int, vararg arguments: Any) = context.getString(id, *arguments)
        override fun count(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)
        override fun percent(whole: Int): String = NumberFormat.getPercentInstance(context.resources.configuration.locales[0]).format(whole / 100.0)
        override fun read(word: Localized) = word.read(context::localizedString)
    }
}

/** Everything that Plain remembers for a site, in one menu (`siteSettingsMenu` in the iPhone's shell; SH-166 to 168, 190, 192). A row is named for what it is about and checked while that is on. */
internal class SiteSettingsMenu(private val words: MenuWords, private val choose: (SiteChoice) -> Unit) {
    /** @param sections the rows of the opening ([com.plainbrowser.core.browsercore.PageSheetModel.siteSettings]); what they say is of [rules] and [site] */
    fun of(sections: List<List<SiteSettingsItem>>, rules: ControlRules, site: SiteFacts) = Menu(
        sections.map { items -> MenuSection(items.flatMap { rows(it, rules, site) }, isSideBySide = items.all { it in ZOOM }) }, words.text(string.s_site_settings_11fe1a57),
    )

    private fun rows(item: SiteSettingsItem, rules: ControlRules, site: SiteFacts): List<MenuItem> = when (item) {
        SiteSettingsItem.ZoomOut -> listOf(step(item, string.s_zoom_out_24649ee0, Glyph.ZoomOut, PageZoom.zoomedOut(site.zoom)))
        SiteSettingsItem.ZoomReset -> listOf(percentage(item, PageZoom.percent(site.zoom)))
        SiteSettingsItem.ZoomIn -> listOf(step(item, string.s_zoom_in_5a982cf9, Glyph.ZoomIn, PageZoom.zoomedIn(site.zoom)))
        SiteSettingsItem.HideItems -> listOf(row(item.id, string.s_hide_distracting_items_34ebd1b8, Glyph.HideItems, SiteChoice.HideItems))
        SiteSettingsItem.HiddenItems -> listOf(hiddenItems(item, words.count(plurals.s_items_d7982605, rules.state.hiddenItemCount)))
        SiteSettingsItem.DesktopSite -> listOf(switch(item, string.s_desktop_site_c0a65b60, Glyph.DesktopSite, site.isDesktop, SiteChoice::Desktop))
        SiteSettingsItem.Blocking -> listOf(switch(item, string.s_content_blocking_d84d1295, Glyph.ContentBlocking, site.isBlocking, SiteChoice::Blocking))
        SiteSettingsItem.OpenedPages -> listOf(row(item.id, string.s_open_blocked_pages_48a5fcd7, Glyph.OpenBlockedPages, SiteChoice.ForgetOpenedPages, isOn = true))
        SiteSettingsItem.PrivacyReport -> listOfNotNull(
            site.report?.let { row(item.id, string.s_privacy_report_ba5dbbaf, Glyph.PrivacyReport, SiteChoice.PrivacyReport(it), words.count(plurals.s_trackers_blocked_926d87a1, it.trackers.count)) },
        )
        SiteSettingsItem.CookieBanners ->
            listOf(switch(item, string.s_cookie_banner_blocking_f59015c9, Glyph.CookieBanners, rules.cookieBanners != CookieBannersItem.TurnOn, SiteChoice::CookieBanners))
        SiteSettingsItem.Appearance -> listOf(appearance(item, rules, site))
        SiteSettingsItem.Popups -> {
            val isAllowed = site.popups == true
            val value = words.text(if (isAllowed) string.s_popups_allowed_73c3289f else string.s_popups_blocked_36a2d6a8)
            listOf(row(item.id, string.s_pop_ups_eae7d40e, Glyph.Popups, SiteChoice.Popups(!isAllowed), value, isAllowed))
        }
        SiteSettingsItem.Permissions -> SitePermission.entries.mapNotNull { permission -> site.permissions[permission]?.let { permission(permission, it) } }
    }

    private fun row(id: String, name: Int, glyph: Glyph, choice: SiteChoice, subtitle: String? = null, isOn: Boolean? = null, isEnabled: Boolean = true) =
        MenuItem.Action(words.text(name), subtitle, glyph, id, isOn = isOn, isEnabled = isEnabled) { choose(choice) }

    private fun switch(item: SiteSettingsItem, name: Int, glyph: Glyph, isOn: Boolean, choice: (Boolean) -> SiteChoice) = row(item.id, name, glyph, choice(!isOn), isOn = isOn)

    // --- Zoom ---

    /** Dimmed at its end. */
    private fun step(item: SiteSettingsItem, name: Int, glyph: Glyph, to: Double?) =
        MenuItem.Action(words.text(name), glyph = glyph, id = item.id, isEnabled = to != null, keepsOpen = true) { to?.let { choose(SiteChoice.Zoom(it)) } }

    /** Never dimmed, so that it is always read in ink. At the page's own size there is nothing to take back. */
    private fun percentage(item: SiteSettingsItem, percent: Int): MenuItem {
        val shown = words.percent(percent)
        val isActual = percent == PageZoom.percent(PageZoom.ACTUAL_SIZE)
        return MenuItem.Action(shown, glyph = Glyph.TextSize, id = item.id, spoken = words.text(if (isActual) string.s_zoom_74566a7b else string.s_zoom_actual_size_3a76cc58, shown), keepsOpen = true) {
            if (!isActual) choose(SiteChoice.Zoom(PageZoom.ACTUAL_SIZE))
        }
    }

    // --- Pages of their own ---

    private fun hiddenItems(item: SiteSettingsItem, count: String) = MenuItem.More(
        words.text(string.s_hidden_items_b2564aed),
        listOf(
            MenuSection(
                listOf(
                    row(SiteSettingsItem.HideItems.id, string.s_hide_more_items_00c0b1fd, Glyph.HideItems, SiteChoice.HideItems),
                    row("menu.showHiddenItems", string.s_show_hidden_items_ed07b6fc, Glyph.ShowItems, SiteChoice.ShowHiddenItems, count),
                ),
            ),
        ),
        count, Glyph.HideItems, item.id,
    )

    /** The menu of the pill's glyph: its title says whose choice the check mark shows. */
    fun ofPageAppearance(rules: ControlRules, site: SiteFacts): Menu {
        val title = words.text(string.s_page_appearance_950e8f6a)
        return Menu(appearances(rules, site), whose(site)?.let { "$title · $it" } ?: title)
    }

    /** Its second line says whose choice the check mark shows. */
    private fun appearance(item: SiteSettingsItem, rules: ControlRules, site: SiteFacts) =
        MenuItem.More(words.text(string.s_appearance_3907fa7f), appearances(rules, site), whose(site), site.appearance.current.glyph, item.id)

    private fun whose(site: SiteFacts) =
        (if (site.appearance.isOwn) string.s_this_site_31dae24b else if (site.appearance.hasDefault) string.s_all_sites_cc1ca559 else null)?.let { words.text(it) }

    /** A private tab's choice never becomes everybody's. */
    private fun appearances(rules: ControlRules, site: SiteFacts): List<MenuSection> {
        val now = site.appearance
        val picks = PICKS.map { (pick, name, does) -> row("pageAppearance.${pick.storedText}", name, pick.glyph, SiteChoice.Appearance(pick), words.text(does), isOn = pick == now.current) }
        val all = if (now.isOwn && !rules.state.isPrivate) listOf(row("pageAppearance.useForAll", string.s_use_for_all_sites_b32f8069, Glyph.OpenTab, SiteChoice.AppearanceForAllSites)) else emptyList()
        return listOf(MenuSection(picks), MenuSection(all)).filter { it.items.isNotEmpty() }
    }

    private val PageAppearance.glyph get() = when (this) {
        PageAppearance.Dark -> Glyph.DarkPage
        PageAppearance.Light -> Glyph.LightPage
        PageAppearance.Off -> Glyph.PageAsMade
    }

    // --- What the site asked for ---

    /** Null for the one that no phone with Android asks for. */
    private fun permission(permission: SitePermission, value: SitePermissionValue): MenuItem? {
        val (name, glyph) = when (permission) {
            SitePermission.Camera -> string.s_camera_03494b0d to Glyph.Camera
            SitePermission.Microphone -> string.s_microphone_186352a8 to Glyph.Microphone
            SitePermission.Location -> string.s_location_15b61974 to Glyph.Location
            SitePermission.Motion -> return null
        }
        val choice = if (value == SitePermissionValue.OFF_IN_SETTINGS) SiteChoice.PhoneSettings(permission) else SiteChoice.Permission(permission, isAllowed = value != SitePermissionValue.ALLOWED)
        return row("menu.permission.${permission.storedText}", name, glyph, choice, words.read(value.label), value == SitePermissionValue.ALLOWED, isEnabled = value != SitePermissionValue.RESTRICTED)
    }

    private companion object {
        val ZOOM = setOf(SiteSettingsItem.ZoomOut, SiteSettingsItem.ZoomReset, SiteSettingsItem.ZoomIn)
        /** The two that change the page come first. */
        val PICKS = listOf(
            Triple(PageAppearance.Dark, string.s_dark_60acc53f, string.s_light_sites_turn_dark_67b5a94b),
            Triple(PageAppearance.Light, string.s_light_dbcd5e7b, string.s_dark_sites_turn_light_40d6784b),
            Triple(PageAppearance.Off, string.s_off_ca7981b4, string.s_as_the_site_made_it_8a3e1424),
        )
    }
}
