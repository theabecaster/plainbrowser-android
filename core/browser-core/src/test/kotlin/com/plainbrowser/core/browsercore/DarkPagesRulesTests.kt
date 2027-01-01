package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Dark Pages' choices and its one suggestion (docs/research/dark-pages-optin.md, "State model"). */
class DarkPagesRulesTests {
    // MARK: Page appearance

    /** The iPhone's answers for each default, each choice of the site and each pick: `browser/page-appearance.json`. */
    @Test fun everyRecordedPick() {
        fun one(name: Any?) = name?.let { PageAppearance.entries.single { entry -> entry.storedText == it } }
        fun choices(of: Map<String, Any?>) = PageAppearanceChoices(one(of.text("default")), fields(of.getValue("sites")).mapValues { one(it.value)!! })
        fun expectShown(case: Map<String, Any?>, choices: PageAppearanceChoices) {
            assertEquals(one(case.text("shows")), choices.appearance(SITE), "shows: $case")
            assertEquals(case.on("own"), choices.hasOwnChoice(SITE), "own: $case")
        }
        val cases = contractFile("page-appearance.json").list("cases")
        expect(cases.isNotEmpty())
        for (case in cases) {
            val start = choices(fields(case.getValue("start")))
            expectShown(case, start)
            assertEquals(PageAppearance.entries.toSet(), case.list("choose").map { one(it.text("pick")) }.toSet())
            for (pick in case.list("choose")) {
                val after = start.choose(one(pick.text("pick"))!!, SITE)
                assertEquals(choices(fields(pick.getValue("after"))), after, "$pick from ${case["start"]}")
                expectShown(pick, after)
            }
            assertEquals(choices(fields(case.getValue("for_all_sites"))), start.useForAllSites(SITE), "for all sites: ${case["start"]}")
        }
    }

    /** Only here: a Swift dictionary is a value, a Kotlin map may be somebody's. */
    @Test fun theChoicesKeepACopyOfTheSites() {
        val sites = mutableMapOf("a.example" to PageAppearance.Dark)
        val choices = PageAppearanceChoices(PageAppearance.Off, sites)
        sites["b.example"] = PageAppearance.Light
        expect(!choices.hasOwnChoice("b.example"))
    }

    @Test fun startsUnchosenAndShowsSitesAsMade() {
        expect(PageAppearanceChoices().appearance(site = "example.com") == PageAppearance.Off)
        expect(FixedChoices.defaultPageAppearance == null)
    }

    @Test fun theFirstPickStaysOnItsSite() {
        for (picked in listOf(PageAppearance.Dark, PageAppearance.Light)) {
            val choices = PageAppearanceChoices().choose(picked, site = "a.example")
            expect(choices.defaultAppearance == null, "a pick on a page never sets the default")
            expect(choices.appearance(site = "a.example") == picked)
            expect(choices.hasOwnChoice("a.example"))
            expect(choices.appearance(site = "b.example") == PageAppearance.Off, "another site is unaffected")
        }
    }

    @Test fun offWithNoDefaultClearsTheSitesOwnChoice() {
        val choices = PageAppearanceChoices(sites = mapOf("a.example" to PageAppearance.Dark, "b.example" to PageAppearance.Light))
            .choose(PageAppearance.Off, site = "a.example")
        expect(!choices.hasOwnChoice("a.example"))
        expect(choices.defaultAppearance == null)
        expect(choices.appearance(site = "b.example") == PageAppearance.Light)
    }

    @Test fun useForAllSitesSetsTheFirstDefault() {
        val choices = PageAppearanceChoices().choose(PageAppearance.Dark, site = "a.example").useForAllSites(from = "a.example")
        expect(choices.defaultAppearance == PageAppearance.Dark)
        expect(!choices.hasOwnChoice("a.example"))
        expect(choices.appearance(site = "new.example") == PageAppearance.Dark)
    }

    @Test fun aPickWithADefaultIsForThatSiteOnly() {
        var choices = PageAppearanceChoices(defaultAppearance = PageAppearance.Dark).choose(PageAppearance.Off, site = "broken.example")
        expect(choices.appearance(site = "broken.example") == PageAppearance.Off)
        expect(choices.hasOwnChoice("broken.example"))
        expect(choices.defaultAppearance == PageAppearance.Dark, "a site's fix never changes the default")
        expect(choices.appearance(site = "other.example") == PageAppearance.Dark)
        // Picking what the default already is: the site follows the default again.
        choices = choices.choose(PageAppearance.Dark, site = "broken.example")
        expect(!choices.hasOwnChoice("broken.example"))
    }

    @Test fun aSiteExceptionSurvivesADefaultChange() {
        val choices = PageAppearanceChoices(defaultAppearance = PageAppearance.Dark)
            .choose(PageAppearance.Off, site = "broken.example")
            .choose(PageAppearance.Light, site = "news.example")
            .useForAllSites(from = "news.example")
        expect(choices.defaultAppearance == PageAppearance.Light)
        expect(!choices.hasOwnChoice("news.example"))
        expect(choices.appearance(site = "broken.example") == PageAppearance.Off, "another site's own choice stays")
        expect(choices.appearance(site = "new.example") == PageAppearance.Light)
    }

    @Test fun aSitesOwnChoiceWinsOverTheDefaultEitherWay() {
        val dark = PageAppearanceChoices(
            defaultAppearance = PageAppearance.Dark, sites = mapOf("l.example" to PageAppearance.Light, "o.example" to PageAppearance.Off),
        )
        expect(dark.appearance(site = "x.example") == PageAppearance.Dark)
        expect(dark.appearance(site = "l.example") == PageAppearance.Light)
        expect(dark.appearance(site = "o.example") == PageAppearance.Off)
        val light = PageAppearanceChoices(defaultAppearance = PageAppearance.Light, sites = mapOf("d.example" to PageAppearance.Dark))
        expect(light.appearance(site = "x.example") == PageAppearance.Light, "Light is a default like Dark")
        expect(light.appearance(site = "d.example") == PageAppearance.Dark)
    }

    // MARK: The suggestion

    @Test fun neverAskedShowsOnTheFirstEligiblePage() {
        expect(DarkPagesSuggestion.NeverAsked.mayShow(site = "a.example", session = 0))
    }

    @Test fun ignoredShowsAgainOnAnotherSiteNextTime() {
        val ignored = DarkPagesSuggestion.NeverAsked.shown(site = "a.example", session = 1)
        expect(ignored == DarkPagesSuggestion.Ignored(site = "a.example", session = 1))
        expect(!ignored.mayShow(site = "b.example", session = 1), "not again in the same session")
        expect(!ignored.mayShow(site = "a.example", session = 2), "not on the site it was ignored on")
        expect(ignored.mayShow(site = "b.example", session = 2), "another site, next time")
        // Ignored again: the same rule from there, with no limit on how often.
        val again = ignored.shown(site = "b.example", session = 2)
        expect(again.mayShow(site = "a.example", session = 3))
        expect(!again.mayShow(site = "b.example", session = 3))
    }

    @Test fun declinedAndAcceptedAreFinal() {
        for (answer in listOf(DarkPagesSuggestion.Declined, DarkPagesSuggestion.Accepted)) {
            expect(!answer.mayShow(site = "a.example", session = 99))
            expect(answer.shown(site = "a.example", session = 99) == answer)
            expect(answer.isAnswered)
        }
    }

    @Test fun showsOnlyAtTheRightMoment() {
        val ready = DarkPagesSuggestion.Moment(
            page = DarkPagesPage.Available, isPrivate = false, settingsLoaded = true, isBarShowing = true, isBusy = false,
        )
        expect(DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = ready))
        var moment = ready
        for (page in listOf(DarkPagesPage.None, DarkPagesPage.Converted, DarkPagesPage.Off)) {
            moment = ready.copy(page = page)
            expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment),
                "$page: the site's own design, applied, or turned off here")
        }
        moment = ready.copy(isPrivate = true)
        expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment), "never private")
        moment = ready.copy(settingsLoaded = false)
        expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment))
        moment = ready.copy(isBarShowing = false)
        expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment))
        moment = ready.copy(isBusy = true)
        expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment), "keyboard, sheet, toast")
        expect(!DarkPagesSuggestion.Declined.shouldShow(site = "a.example", session = 0, at = ready))
        expect(!DarkPagesSuggestion.Accepted.shouldShow(site = "a.example", session = 0, at = ready))
        moment = ready.copy(hasDefault = true)
        expect(!DarkPagesSuggestion.NeverAsked.shouldShow(site = "a.example", session = 0, at = moment),
            "a default page appearance is already an answer")
    }

    // The iPhone keeps the answer in its user defaults and reads it back in both tests below. Here the record is a value, and writing it down
    // belongs to the settings of :core:storage (plan 04, D8), whose tests read it back.

    @Test fun aClearForgetsTheSiteAndNotTheSession() {
        val cleared = DarkPagesSuggestionRecord(session = 4).shown("a.example").withoutSite()
        assertEquals(DarkPagesSuggestion.Ignored(site = "", session = 4), cleared.state)
        for (site in listOf("a.example", "b.example")) {
            assertEquals(false, cleared.state.mayShow(site, cleared.session), "not in the same session")
            assertEquals(true, cleared.beginSession().let { it.state.mayShow(site, it.session) }, "in a later one on any site")
        }
        for (record in listOf(DarkPagesSuggestionRecord(session = 4), DarkPagesSuggestionRecord(session = 4).answer(true), DarkPagesSuggestionRecord(session = 4).answer(false))) {
            assertEquals(record, record.withoutSite())
        }
    }

    @Test fun storeRemembersAndAnswersOnce() {
        var record = DarkPagesSuggestionRecord()
        expect(record.state == DarkPagesSuggestion.NeverAsked)
        record = record.shown(site = "a.example")
        expect(record.state == DarkPagesSuggestion.Ignored(site = "a.example", session = 0))
        expect(!record.state.mayShow(site = "b.example", session = record.session))
        val first = record.session
        record = record.beginSession()
        expect(record.session == first + 1, "sessions count across launches")
        expect(record.state.mayShow(site = "b.example", session = record.session))
        record = record.answer(false)
        expect(record.state == DarkPagesSuggestion.Declined)
        record = record.answer(true)
        expect(record.state == DarkPagesSuggestion.Declined, "an answer is final: turning it on later changes nothing here")
        expect(record.shown(site = "c.example").state == DarkPagesSuggestion.Declined)
    }

    @Test fun settingsSwitchCountsAsAccepted() {
        val record = DarkPagesSuggestionRecord(DarkPagesSuggestion.Ignored(site = "a.example", session = 1), session = 1).answer(true)
        expect(record.state == DarkPagesSuggestion.Accepted)
        expect(!record.state.mayShow(site = "b.example", session = 5))
    }

    private companion object { const val SITE = "site.example" }
}
