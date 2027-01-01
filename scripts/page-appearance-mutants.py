#!/usr/bin/env python3
"""Breaks the rules of the page appearance's menu and of its suggestion's moment one by one, in a copy, and checks that the tests of :ui:shell notice each.

scripts/page-appearance-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone. The names begin with the part they belong to (choices, moment, offer, card).
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

MENU, MOMENT, CARD, MORE = "SiteSettingsMenu.kt", "PageAppearanceMoment.kt", "PageAppearanceCard.kt", "MoreSheet.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("choices: a private tab's choice is everybody's", MENU, "now.isOwn && !rules.state.isPrivate", "now.isOwn"),
    ("choices: the default is offered for all sites", MENU, "now.isOwn && !rules.state.isPrivate", "!rules.state.isPrivate"),
    ("choices: nothing says whose it is", MENU, 'whose(site)?.let { "$title · $it" } ?: title', "title"),
    ("choices: the default says this site", MENU, "if (site.appearance.isOwn) string.s_this_site_31dae24b else", ""),
    ("choices: no default says all sites", MENU, "if (site.appearance.hasDefault) string.s_all_sites_cc1ca559 else null", "string.s_all_sites_cc1ca559"),
    ("choices: nothing is checked", MENU, "isOn = pick == now.current", "isOn = false"),
    ("moment: a page asks twice", MOMENT, " || isSame && old.state == DarkPagesPage.Available", ""),
    ("moment: a reload is the same page", MOMENT, " && !(to.isLoading && !old.isLoading)", ""),
    ("moment: the card stays over another page", MOMENT, "if (!isSame || to.state != DarkPagesPage.Available) gone()", "if (!isSame || to.state != DarkPagesPage.Available) Unit"),
    ("moment: a private tab asks", MOMENT, "of.isPrivate || site == null", "site == null"),
    ("moment: the card shows behind a menu", MOMENT, "if (host.isMenuOpen) {", "if (false) {"),
    ("moment: a closed menu brings nothing", MOMENT, "if (waitsForMenu) again()", ""),
    ("moment: the card shows over what covers the page", MOMENT, "        if (host.isPageCovered) return\n", ""),
    ("moment: a page that loads is at rest", MOMENT, "host.isBusy || now.isLoading", "host.isBusy"),
    ("moment: a card that showed does not count", MOMENT, "        host.record = record.shown(site)\n", ""),
    ("moment: No Thanks is forgotten", MOMENT, "host.record = host.record.answer(accepted = false)", "{}"),
    ("offer: a late answer counts", MOMENT, "        if (!isOpen) return\n", ""),
    ("offer: its card stays", MOMENT, "        leaves?.invoke(how)\n", ""),
    ("offer: one without room counts", MOMENT, "        if (!host.show(next)) return next.end(PageAppearanceCard.Outcome.Hidden)\n", "        host.show(next)\n"),
    ("offer: it stays after a default", MOMENT, "to.hasDefault || to.theme != offer?.theme", "to.theme != offer?.theme"),
    ("offer: it stays in other colors", MOMENT, "to.hasDefault || to.theme != offer?.theme", "to.hasDefault"),
    ("offer: another tab has it too", MOMENT, "old.tab == to.tab && ", ""),
    ("offer: another profile has it too", MOMENT, "old.profile == to.profile && ", ""),
    ("offer: a private window has it too", MOMENT, "old.isPrivate == to.isPrivate && ", ""),
    ("card: it jumps as it turns", CARD, "from = if (ink == 0.0) ENTERING else at(ink)", "from = ENTERING"),
    ("choices: the glyph comes before its row", MORE, "if (has(SiteSettingsItem.Appearance)) rules.pageAppearanceIndicator else PageAppearanceIndicator.Hidden", "rules.pageAppearanceIndicator"),
    ("moment: Use Dark changes nothing", MOMENT, "                host.makeDefault(theme)\n", ""),
]

TESTS = {MENU: ["SiteSettingsMenuTests"], MORE: ["SiteSettingsMenuTests"], MOMENT: ["PageAppearanceMomentTests"], CARD: ["PageAppearanceMomentTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("page-appearance-mutants", BREAKS, TESTS, module="ui/shell", task="testDebugUnitTest", only=sum(TESTS.values(), [])))
