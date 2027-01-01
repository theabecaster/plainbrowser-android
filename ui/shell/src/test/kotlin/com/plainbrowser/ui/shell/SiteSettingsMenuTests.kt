package com.plainbrowser.ui.shell

import android.content.Context
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.Localized
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageAppearanceIndicator
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetFacts
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.SiteAppearance
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Site Settings in each state, with every row built, as the iPhone has them. A text is said by the name of its resource. */
class SiteSettingsMenuTests {
    private object Names : MenuWords {
        private val names = listOf(com.plainbrowser.platform.strings.R.string::class.java, com.plainbrowser.platform.strings.R.plurals::class.java)
            .flatMap { it.fields.toList() }.associate { it.getInt(null) to it.name.removePrefix("s_").substringBeforeLast('_') }

        override fun text(id: Int, vararg arguments: Any) = (listOf(names.getValue(id)) + arguments).joinToString(" ")
        override fun count(id: Int, count: Int) = "$count ${names.getValue(id)}"
        override fun percent(whole: Int) = "$whole%"
        override fun read(word: Localized) = word.english
    }

    private val chosen = mutableListOf<SiteChoice>()
    private val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, listCount = 1)

    private fun menu(site: SiteFacts = SiteFacts(), state: ChromeState = page) = ControlRules(state).let { rules ->
        SiteSettingsMenu(Names) { chosen += it }.of(PageSheetModel.of(rules, PageSheetFacts(site = site), { true }, { true }).siteSettings, rules, site)
    }

    /** One line for a row: a check mark that is there or could be, dimmed in brackets, its second line, the rows behind it. */
    private fun MenuItem.said(): String {
        val mark = when ((this as? MenuItem.Action)?.isOn) { true -> "+"; false -> "-"; null -> "" }
        val words = mark + title + (subtitle?.let { " ($it)" } ?: "")
        return (if (isEnabled) words else "[$words]") + if (this is MenuItem.More) sections.said().toString() else ""
    }
    private fun List<MenuSection>.said() = filter { it.items.isNotEmpty() }.map { section -> section.items.map { it.said() } }
    private fun List<MenuSection>.all(): List<MenuItem> = flatMap { it.items }.flatMap { listOf(it) + if (it is MenuItem.More) it.sections.all() else emptyList() }
    private fun List<MenuSection>.id(id: String) = all().first { it.id == id }
    private fun List<MenuSection>.choose(id: String) = chosen.also { it.clear(); (id(id) as MenuItem.Action).action() }.toList()

    private val appearance = "appearance[[-dark (light_sites_turn_dark), -light (dark_sites_turn_light), +off (as_the_site_made_it)]]"

    /** Nothing applies a choice yet: neither the row nor the pill's glyph, which has the same ones, is in a normal build. */
    @Test fun aNormalBuildHasNoPageAppearance() {
        val rules = ControlRules(page.copy(pageAppearance = PageAppearance.Dark, pageAppearanceIsOwn = true))
        assertEquals(PageAppearanceIndicator.Dark, rules.pageAppearanceIndicator)
        assertEquals(PageAppearanceIndicator.Hidden, Normal.pageAppearance(rules))
        val site = SiteFacts(appearance = SiteAppearance(PageAppearance.Dark, isOwn = true))
        val rows = SiteSettingsMenu(Names) {}.of(PageSheetModel.of(rules, PageSheetFacts(site = site)).siteSettings, rules, site).sections.all()
        assertTrue("the others are there", rows.isNotEmpty())
        assertEquals(emptyList<String>(), rows.mapNotNull { it.id }.filter { "ageAppearance" in it })
    }

    private object Normal : MoreSheet {
        override fun content(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions) = error("it is not opened")
    }

    @Test fun aPageWithNothingOfItsOwn() {
        val menu = menu()
        assertEquals("site_settings", menu.title)
        assertEquals(
            listOf(listOf("zoom_out", "100%", "zoom_in"), listOf("hide_distracting_items"), listOf("-desktop_site", "+content_blocking", "+cookie_banner_blocking", appearance)),
            menu.sections.said(),
        )
        assertEquals("the zoom alone stands side by side", listOf(true, false, false), menu.sections.map { it.isSideBySide })
    }

    @Test fun aSiteWithAllOfThem() {
        val menu = menu(
            SiteFacts(
                zoom = 1.25, isDesktop = true, wasOpenedAnyway = true, blockedTrackers = 7, popups = true, appearance = SiteAppearance(PageAppearance.Dark, isOwn = true, hasDefault = true),
                permissions = SitePermission.entries.associateWith { SitePermissionValue.ALLOWED },
            ),
            page.copy(hiddenItemCount = 3),
        )
        assertEquals(
            listOf(
                listOf("zoom_out", "125%", "zoom_in"),
                listOf("hidden_items (3 items)[[hide_more_items, show_hidden_items (3 items)]]"),
                listOf(
                    "+desktop_site", "+content_blocking", "+open_blocked_pages", "privacy_report (7 trackers_blocked)", "+cookie_banner_blocking",
                    "appearance (this_site)[[+dark (light_sites_turn_dark), -light (dark_sites_turn_light), -off (as_the_site_made_it)], [use_for_all_sites]]", "+pop_ups (popups_allowed)",
                ),
                listOf("+camera (sitePermission.allowed)", "+microphone (sitePermission.allowed)", "+location (sitePermission.allowed)"),
            ),
            menu.sections.said(),
        )
        val ids = menu.sections.all().mapNotNull { it.id }
        assertEquals("each can be found", menu.sections.all().size, ids.toSet().size)
    }

    @Test fun whatIsOff() = assertEquals(
        listOf("-desktop_site", "-content_blocking", "-cookie_banner_blocking", appearance, "-pop_ups (popups_blocked)"),
        menu(SiteFacts(isBlocking = false, wasOpenedAnyway = true, blockedTrackers = 7, popups = false), page.copy(isCookieBannersOff = true)).sections.said()[2],
    )

    @Test fun aPDFCanBeZoomedAndNothingElse() = assertEquals(listOf(listOf("zoom_out", "100%", "zoom_in")), menu(state = page.copy(isWebPage = false, isPDF = true)).sections.said())

    @Test fun theZoomEndsAtItsEnds() {
        assertEquals(listOf("[zoom_out]", "50%", "zoom_in"), menu(SiteFacts(zoom = 0.5)).sections.said().first())
        assertEquals(listOf("zoom_out", "300%", "[zoom_in]"), menu(SiteFacts(zoom = 3.0)).sections.said().first())
    }

    @Test fun aStepOfTheZoomKeepsTheMenu() {
        val menu = menu(SiteFacts(zoom = 1.15)).sections
        assertTrue(menu.first().items.all { (it as MenuItem.Action).keepsOpen })
        assertFalse(menu.drop(1).all().filterIsInstance<MenuItem.Action>().any { it.keepsOpen })
        assertEquals(listOf(SiteChoice.Zoom(1.25)), menu.choose("menu.zoomIn"))
        assertEquals(HapticKind.Selection, chosen.single().haptic)
        assertEquals(listOf(SiteChoice.Zoom(1.0)), menu.choose("menu.zoomOut"))
        assertEquals("the page's own size is felt", HapticKind.Tap, chosen.single().haptic)
        assertEquals(listOf(SiteChoice.Zoom(1.0)), menu.choose("menu.zoomReset"))
        assertEquals("zoom_actual_size 115%", menu.id("menu.zoomReset").spoken)
    }

    @Test fun atItsOwnSizeThereIsNothingToTakeBack() {
        val menu = menu().sections
        assertEquals("zoom 100%", menu.id("menu.zoomReset").spoken)
        assertEquals(emptyList<SiteChoice>(), menu.choose("menu.zoomReset"))
    }

    @Test fun aSwitchAsksForTheOtherState() {
        val menu = menu(SiteFacts(popups = false)).sections
        assertEquals(listOf(SiteChoice.Desktop(true)), menu.choose("menu.desktopSite"))
        assertEquals(listOf(SiteChoice.Blocking(false)), menu.choose("menu.blocking"))
        assertEquals(listOf(SiteChoice.CookieBanners(false)), menu.choose("menu.cookieBanners"))
        assertEquals(listOf(SiteChoice.Popups(true)), menu.choose("menu.popups"))
        assertEquals(HapticKind.Selection, chosen.single().haptic)
        assertEquals(listOf(SiteChoice.Appearance(PageAppearance.Dark)), menu.choose("pageAppearance.dark"))
    }

    private fun pill(site: SiteAppearance, state: ChromeState = page) = SiteSettingsMenu(Names) { chosen += it }.ofPageAppearance(ControlRules(state), SiteFacts(appearance = site))

    @Test fun thePillsMenuSaysInItsTitleWhoseChoiceItIs() {
        assertEquals("page_appearance", pill(SiteAppearance()).title)
        assertEquals("page_appearance · all_sites", pill(SiteAppearance(PageAppearance.Dark, hasDefault = true)).title)
        assertEquals("page_appearance · this_site", pill(SiteAppearance(PageAppearance.Light, isOwn = true, hasDefault = true)).title)
    }

    @Test fun thePillsMenuHasTheRowsOfSiteSettings() {
        val picks = listOf("-dark (light_sites_turn_dark)", "+light (dark_sites_turn_light)", "-off (as_the_site_made_it)")
        val own = SiteAppearance(PageAppearance.Light, isOwn = true)
        assertEquals(listOf(picks, listOf("use_for_all_sites")), pill(own).sections.said())
        assertEquals("a private tab's choice stays in it", listOf(picks), pill(own, page.copy(isPrivate = true)).sections.said())
        assertEquals("the default is nobody's to spread", listOf(picks), pill(SiteAppearance(PageAppearance.Light, hasDefault = true)).sections.said())
        assertEquals(listOf(SiteChoice.Appearance(PageAppearance.Off)), pill(own).sections.choose("pageAppearance.off"))
        assertEquals(listOf(SiteChoice.AppearanceForAllSites), pill(own).sections.choose("pageAppearance.useForAll"))
        assertEquals(HapticKind.Selection, chosen.single().haptic)
    }

    @Test fun whatOpensSomethingIsNotFelt() {
        val menu = menu(SiteFacts(blockedTrackers = 1)).sections
        for ((id, choice) in listOf("menu.privacyReport" to SiteChoice.PrivacyReport, "menu.hideItems" to SiteChoice.HideItems)) {
            assertEquals(listOf(choice), menu.choose(id))
            assertEquals(null, chosen.single().haptic)
        }
    }

    @Test fun aPermissionIsFeltOnceItIsWritten() {
        val choice = SiteChoice.Permission(SitePermission.Camera, false)
        assertEquals("not at the tap", null, choice.haptic)
        assertEquals(listOf(HapticKind.Selection, HapticKind.NothingThere), listOf(true, false).map(choice::felt))
    }

    @Test fun whoseAppearanceItIs() {
        fun row(appearance: SiteAppearance, state: ChromeState = page) = menu(SiteFacts(appearance = appearance), state).sections.id("menu.pageAppearance") as MenuItem.More
        assertEquals(null, row(SiteAppearance()).subtitle)
        assertEquals("all_sites", row(SiteAppearance(PageAppearance.Dark, hasDefault = true)).subtitle)
        assertEquals(2, row(SiteAppearance(PageAppearance.Dark, isOwn = true)).sections.count { it.items.isNotEmpty() })
        assertEquals("a private choice stays there", 1, row(SiteAppearance(PageAppearance.Dark, isOwn = true), page.copy(isPrivate = true)).sections.count { it.items.isNotEmpty() })
    }

    @Test fun whatTheSiteAskedFor() {
        fun of(value: SitePermissionValue) = menu(SiteFacts(permissions = mapOf(SitePermission.Camera to value))).sections.also { chosen.clear() }
        assertEquals(listOf("-camera (Not Allowed Here)"), of(SitePermissionValue.NOT_ALLOWED_HERE).said().last())
        assertEquals(listOf("-camera (Off in Settings)"), of(SitePermissionValue.OFF_IN_SETTINGS).said().last())
        assertEquals(listOf("[-camera (Restricted)]"), of(SitePermissionValue.RESTRICTED).said().last())
        assertEquals(listOf(SiteChoice.Permission(SitePermission.Camera, false)), of(SitePermissionValue.ALLOWED).choose("menu.permission.camera"))
        assertEquals(listOf(SiteChoice.Permission(SitePermission.Camera, true)), of(SitePermissionValue.NOT_ALLOWED_HERE).choose("menu.permission.camera"))
        assertEquals(listOf(SiteChoice.PhoneSettings(SitePermission.Camera)), of(SitePermissionValue.OFF_IN_SETTINGS).choose("menu.permission.camera"))
        assertEquals("no phone with Android asks for it", listOf<List<String>>(), menu(SiteFacts(permissions = mapOf(SitePermission.Motion to SitePermissionValue.ALLOWED))).sections.said().drop(3))
    }
}
