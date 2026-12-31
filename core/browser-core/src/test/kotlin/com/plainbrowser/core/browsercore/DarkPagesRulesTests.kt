package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Dark Pages' choices and its one suggestion (docs/research/dark-pages-optin.md, "State model"). */
class DarkPagesRulesTests {
    // MARK: Page appearance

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

    @Test fun theFirstPickBecomesTheDefaultForEverySite() {
        val (choices, outcome) = PageAppearanceChoices().choose(PageAppearance.Dark, site = "a.example")
        expect(outcome == PageAppearanceChoices.Outcome.BecameDefault(previous = null))
        expect(choices.defaultAppearance == PageAppearance.Dark)
        expect(choices.appearance(site = "new.example") == PageAppearance.Dark, "the default applies to a new site")
        expect(!choices.hasOwnChoice("a.example"))
    }

    @Test fun laterPicksAreForThatSiteOnly() {
        val picked = PageAppearanceChoices(defaultAppearance = PageAppearance.Dark).choose(PageAppearance.Off, site = "broken.example")
        var choices = picked.choices
        expect(picked.outcome == PageAppearanceChoices.Outcome.ThisSite)
        expect(choices.appearance(site = "broken.example") == PageAppearance.Off)
        expect(choices.hasOwnChoice("broken.example"))
        expect(choices.defaultAppearance == PageAppearance.Dark, "a site's fix never changes the default")
        expect(choices.appearance(site = "other.example") == PageAppearance.Dark)
        // Picking what the default already is: the site follows the default again.
        choices = choices.choose(PageAppearance.Dark, site = "broken.example").choices
        expect(!choices.hasOwnChoice("broken.example"))
    }

    @Test fun aSiteExceptionSurvivesADefaultChange() {
        val choices = PageAppearanceChoices(defaultAppearance = PageAppearance.Dark)
            .choose(PageAppearance.Off, site = "broken.example").choices
            .choose(PageAppearance.Light, site = "news.example").choices
            .useForAllSites(from = "news.example")
        expect(choices.defaultAppearance == PageAppearance.Light)
        expect(!choices.hasOwnChoice("news.example"))
        expect(choices.appearance(site = "broken.example") == PageAppearance.Off, "another site's own choice stays")
        expect(choices.appearance(site = "new.example") == PageAppearance.Light)
    }

    @Test fun thisSiteOnlyUndoesAFirstPick() {
        val picked = PageAppearanceChoices().choose(PageAppearance.Light, site = "a.example")
        val outcome = picked.outcome as PageAppearanceChoices.Outcome.BecameDefault // the first pick becomes the default
        val choices = picked.choices.keepForThisSiteOnly(PageAppearance.Light, site = "a.example", previous = outcome.previous)
        expect(choices.defaultAppearance == null)
        expect(choices.appearance(site = "a.example") == PageAppearance.Light)
        expect(choices.appearance(site = "b.example") == PageAppearance.Off)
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

    @Test fun theFirstPickOfLightBecomesTheDefaultLikeDark() {
        val first = PageAppearanceChoices().choose(PageAppearance.Light, site = "a.example")
        expect(first.outcome == PageAppearanceChoices.Outcome.BecameDefault(previous = null))
        expect(first.choices.appearance(site = "new.example") == PageAppearance.Light)
        val (choices, outcome) = first.choices.choose(PageAppearance.Dark, site = "b.example")
        expect(outcome == PageAppearanceChoices.Outcome.ThisSite)
        expect(choices.appearance(site = "b.example") == PageAppearance.Dark)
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
}
