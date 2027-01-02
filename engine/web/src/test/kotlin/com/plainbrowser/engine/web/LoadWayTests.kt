package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormsKept
import com.plainbrowser.core.browsercore.downloadWaysKept
import com.plainbrowser.core.http.WebSource
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Navigations whose name begins with "p" are a page's. They are told apart by the object, so each name is made once. */
class LoadWayTests {
    private val clock = TestTimeSource()
    private val way = LoadWay<String>(clock).apply { isAt(HERE) }

    private fun came(address: String) = way.came(address)?.run { isApps to isForeign }

    /** As the engine does it: its request goes out at once. */
    private fun asked(address: String, isApps: Boolean = true) {
        if (isApps) way.asked(address, isApps = true) else way.leads(address)
        way.requested(address, isForm = false)
    }

    private fun starts(navigation: String, address: String) = way.started(navigation, address, isPages = navigation.startsWith("p"))

    /** One load from its beginning to its last redirect. */
    private fun goes(navigation: String, vararg path: String) {
        asked(path.first(), isApps = !navigation.startsWith("p"))
        starts(navigation, path.first())
        path.drop(1).forEach { sends(navigation, it) }
    }

    /** The client hears it first, without a name. */
    private fun sends(navigation: String, address: String) {
        way.sentOn(address)
        way.sentOn(navigation, address)
    }

    @Test fun whatTheAppLoadsIsThePersons() {
        goes("n1", "https://a.com/f#x", "https://www.a.com/g")
        assertEquals(true to false, came("https://www.a.com/g#y"))
        assertEquals(null, came("https://www.a.com/g"), "once")
        way.ended("n1", hasCome = false)
        asked("https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"), "the engine tells no start before the file")
        asked("https://a.com/f", isApps = false)
        assertEquals(false to false, came("https://a.com/f"))
    }

    /** It writes the host in small letters, and no port that goes without saying. */
    /** A file may come after its load has ended, and then another one is on its way. */
    @Test fun aFileIsOfTheAgentItWasAskedForWith() {
        way.asked("https://a.example/one", isApps = true)
        way.started("one", "https://a.example/one", isPages = false, agent = "desktop")
        way.sentOn("https://a.example/file")
        way.sentOn("one", "https://a.example/file")
        way.ended("one", hasCome = false)
        way.asked("https://b.example/", isApps = true)
        way.started("two", "https://b.example/", isPages = false, agent = "phone")
        assertEquals("desktop", way.came("https://a.example/file")?.agent)
        way.asked("https://c.example/file", isApps = true)
        assertNull(way.came("https://c.example/file")?.agent, "its start was not told")
    }

    @Test fun theEngineWritesAnAddressInItsOwnWay() {
        way.asked("HTTPS://A.com:443", isApps = true)
        way.requested("https://a.com/", isForm = false)
        assertEquals(true to false, came("https://a.com/"))
        asked("https://A.com/%7Ef")
        assertEquals(true to false, came("https://A.com/%7Ef"), "or as it was asked for")
    }

    /** One that had a part in it may have chosen where it ends. */
    @Test fun anotherSiteOnTheWayIsKept() {
        for (apps in listOf("n", "p")) for (path in listOf(listOf("https://evil.test/", "https://bank.test/f"), listOf("https://bank.test/", "https://evil.test/", "https://bank.test/f"), listOf("https://evil.test/", "https://bank.test/login", "https://bank.test/f"))) {
            goes(apps, *path.toTypedArray())
            assertEquals((apps == "n") to true, came("https://bank.test/f"), "$path")
            way.ended(apps, hasCome = false)
        }
        goes("n1", "http://a.com/", "https://a.com/")
        assertEquals(true to true, came("https://a.com/"), "a site has its scheme")
    }

    /** The client hears of the redirects, and only then the start is told. */
    @Test fun aStartThatIsToldLateIsKnownByWhatTheClientHeard() {
        for ((path, right) in listOf(listOf("https://a.com/2", "https://a.com/f") to (true to false), listOf("https://b.com/2", "https://a.com/f") to (true to true), emptyList<String>() to (false to true))) {
            val page = "n$path"
            asked("https://a.com/1")
            path.forEach(way::sentOn)
            starts(page, "https://a.com/f")
            assertEquals(right, came("https://a.com/f"), "$path")
            way.ended(page, hasCome = true)
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** The app goes on with what a page began, in a window of nobody's or in the place of a try, and the engine takes the app's own for the page's there. Its start may be told before its link. */
    @Test fun whoBeganItStaysWhoeverGoesOn() {
        for (apps in listOf(true, false)) for (isStartFirst in listOf(true, false)) {
            way.asked("https://bank.test/1", apps, isInPage = true)
            if (isStartFirst) starts("p1", "https://bank.test/1")
            way.leads("https://bank.test/1")
            way.requested("https://bank.test/1", isForm = false)
            if (!isStartFirst) starts("p1", "https://bank.test/1")
            sends("p1", "https://bank.test/f")
            val came = way.came("https://bank.test/f")!!
            assertEquals(listOf(apps, if (apps) null else HERE, false), came.run { listOf(isApps, page, isForeign) })
            assertEquals(null, came("https://bank.test/f"), "it was one load")
            way.ended("p1", hasCome = false)
        }
    }

    /** The next page is there as the file comes. */
    @Test fun aLoadKnowsThePageThatBeganIt() {
        asked("https://bank.test/f", isApps = false)
        way.isAt("https://bank.test/")
        assertEquals(HERE, way.came("https://bank.test/f")!!.page)
        way.requested("https://bank.test/g", isForm = true)
        assertEquals("https://bank.test/", way.came("https://bank.test/g")!!.page)
    }

    /** A start, and before or after it the page's word. Without that it is a load that nobody told of, as where the page loads itself anew. */
    @Test fun aLoadThatNobodyToldOfIsAnotherSites() {
        way.requested("https://a.com/f", isForm = false)
        assertEquals(false to true, came("https://a.com/f"))
        clock += FixedChoices.downloadFormGrace
        assertEquals(null, came("https://a.com/f"), "its start would have come by now")
        starts("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
        way.ended("p1", hasCome = false)
        starts("p2", "https://a.com/f")
        way.leads("https://a.com/f")
        assertEquals(false to false, came("https://a.com/f"))
        way.ended("p2", hasCome = false)
        starts("n3", "https://a.com/f")
        way.leads("https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"), "a load of the app that it did not ask for")
    }

    // Two at a time.

    @Test fun twoThatAreOpenAreKnownByTheirAddresses() {
        goes("n1", "https://a.com/1")
        asked("https://a.com/2", isApps = false)
        way.ended("n1", hasCome = false)
        assertEquals(true to false, came("https://a.com/1"))
        assertEquals(false to false, came("https://a.com/2"))
        asked("https://a.com/3")
        assertEquals(true to false, came("https://a.com/3"))
    }

    /** The person's load and the page's stand at one address, and either may have brought the file. */
    @Test fun whereAPagesLoadStandsTooItIsThePages() {
        goes("n1", "https://a.com/1", "https://a.com/f")
        goes("p1", "https://b.com/1", "https://a.com/f")
        assertEquals(List(2) { false to true }, List(2) { came("https://a.com/f") })
    }

    /** Which of the two had the first file is not known, so neither is let go of. */
    @Test fun eachFileOfTwoNamesThePage() {
        for (load in listOf("p1", "n1")) goes(load, "https://a.com/f")
        assertEquals(List(2) { HERE }, List(2) { way.came("https://a.com/f")!!.page })
    }

    /** One waits at the address of a start, and the other one may have been led there. The start is either's, and so is the page that came. */
    @Test fun aStartThatMayBeEithersLeavesBothUnsure() {
        asked("https://a.com/f")
        asked("https://a.com/1")
        way.sentOn("https://a.com/f")
        starts("n1", "https://a.com/f")
        way.ended("n1", hasCome = true)
        assertEquals(false to true, came("https://a.com/1"))
    }

    /** The app's load in the page has had its file, and its start is still to come. So has that of the page's link. */
    @Test fun aStartWhereTheAppsLoadWasLeavesTheNextUnsure() {
        way.asked("https://a.com/f", isApps = true, isInPage = true)
        assertEquals(true to false, came("https://a.com/f"))
        way.leads("https://a.com/f")
        starts("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** Nobody has told how it began, so it may have been led on unseen. Once it is over the next one is sure. */
    @Test fun nobodysKnownLoadMayBeAnywhere() {
        starts("n0", "https://b.com/1")
        goes("n1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
        for (load in listOf("n0", "n1")) way.ended(load, hasCome = true)
        goes("n2", "https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
    }

    /** The word is for the address where the first one stands, and may be the second one's, whose start is still to come. */
    @Test fun aLoadWithoutItsStartMayBeWhereAWordLeads() {
        goes("n1", "https://a.com/1", "https://a.com/f")
        asked("https://a.com/2")
        way.sentOn("https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** As an engine told it: both had been asked for, and the redirect of the second was heard before either start. */
    @Test fun theOneBeforeStartsAfterTheNextWasSentOn() {
        for (from in listOf("https://a.com", "https://b.com")) {
            val (first, second) = "n1$from" to "n2$from"
            way.over()
            way.asked("https://a.com/", isApps = true)
            way.over()
            way.asked("$from/to", isApps = true)
            way.requested("https://a.com/", isForm = false)
            way.requested("$from/to", isForm = false)
            way.sentOn("https://a.com/f")
            starts(first, "https://a.com/")
            way.ended(first, hasCome = false)
            starts(second, "https://a.com/f")
            way.sentOn(second, "https://a.com/f")
            way.ended(second, hasCome = false)
            assertEquals(true to (from != "https://a.com"), came("https://a.com/f"))
        }
    }

    /** As an engine told it: a service worker led on, and the only request is that for the new address. It comes before the start, or after the redirect was named. */
    @Test fun whereAWorkerLeadsOnTheRequestIsForTheNewAddress() {
        for (isEarly in listOf(true, false)) {
            val load = "n$isEarly"
            way.asked("https://a.com/on", isApps = true)
            if (!isEarly) starts(load, "https://a.com/on")
            way.sentOn("https://a.com/f")
            if (isEarly) { way.requested("https://a.com/f", isForm = false); starts(load, "https://a.com/f") }
            way.sentOn(load, "https://a.com/f")
            if (!isEarly) way.requested("https://a.com/f", isForm = false)
            way.ended(load, hasCome = false)
            assertEquals(true to false, came("https://a.com/f"), "$isEarly")
        }
    }

    /** For a site with a worker, where that one leaves the load alone: one for each address. Another one is a page's that loads itself anew. */
    @Test fun eachRedirectHasOneRequest() {
        for (isEarly in listOf(true, false)) for (isAnother in listOf(false, true)) {
            val load = "n$isEarly$isAnother"
            goes(load, "https://a.com/1")
            way.sentOn("https://a.com/f")
            if (isEarly) way.requested("https://a.com/f", isForm = false)
            way.sentOn(load, "https://a.com/f")
            if (!isEarly) way.requested("https://a.com/f", isForm = false)
            if (isAnother) way.requested("https://a.com/f", isForm = false)
            way.ended(load, hasCome = false)
            assertEquals(!isAnother to isAnother, came("https://a.com/f"), "$isEarly, $isAnother")
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** Both requests come before the redirect is named. The second one is that of a page that loads itself anew. */
    @Test fun aSecondRequestBeforeTheNameIsAnotherLoads() {
        goes("n1", "https://a.com/1")
        way.sentOn("https://a.com/f")
        repeat(2) { way.requested("https://a.com/f", isForm = false) }
        way.sentOn("n1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** A service worker had answered, so the load itself has no request. */
    @Test fun aRequestAfterTheFileOrTheEndIsAnotherLoads() {
        way.asked("https://a.com/1", isApps = true)
        assertEquals(true to false, came("https://a.com/1"))
        way.requested("https://a.com/1", isForm = false)
        assertEquals(false to true, came("https://a.com/1"), "after the file")
        way.asked("https://a.com/2", isApps = true)
        starts("n1", "https://a.com/2")
        way.ended("n1", hasCome = false)
        way.requested("https://a.com/2", isForm = false)
        assertEquals(false to true, came("https://a.com/2"), "after the end")
    }

    /** Its request for the new address looks like that of another form, so the file of either is asked for with a question, and no load of the person's has it. */
    @Test fun aFormThatIsSentAgainAsItIsIsUnsure() {
        for (isOver in listOf(false, true)) {
            val (form, load) = "p$isOver" to "n$isOver"
            way.requested("https://a.com/1", isForm = true)
            starts(form, "https://a.com/1")
            way.sentOn(form, "https://a.com/f")
            if (isOver) way.ended(form, hasCome = true)
            way.requested("https://a.com/f", isForm = true)
            assertEquals(false to true, came("https://a.com/f"))
            if (!isOver) {
                way.ended(form, hasCome = false)
                goes(load, "https://a.com/f")
                assertEquals(false to true, came("https://a.com/f"), "the other one's may still come")
                way.ended(load, hasCome = false)
            }
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
        way.requested("https://a.com/f", isForm = true)
        assertEquals(false to false, came("https://a.com/f"), "a second later")
    }

    /** For a second its request may still be that of the form before, sent again as it is. */
    @Test fun aFormRightAfterOneThatWasLedThereAsks() {
        for ((load, isLater) in listOf("p1" to false, "p2" to true)) {
            val again = "$load again"
            way.requested("https://a.com/1", isForm = true)
            starts(load, "https://a.com/1")
            way.sentOn("https://a.com/f")
            way.sentOn(load, "https://a.com/f")
            way.ended(load, hasCome = false)
            assertEquals(false to false, came("https://a.com/f"), "the one that was led there")
            if (isLater) clock += FixedChoices.downloadFormGrace
            way.requested("https://a.com/f", isForm = true)
            starts(again, "https://a.com/f")
            way.ended(again, hasCome = false)
            assertEquals(false to !isLater, came("https://a.com/f"), "a second later: $isLater")
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
    }

    // Loads whose addresses cross: what the one brings there may be the other's.

    @Test fun aPagesLoadWhereThePersonsHasBeenLeavesItUnsure() {
        goes("n1", "https://a.com/f")
        sends("n1", "https://a.com/1")
        way.leads("https://a.com/f")
        assertEquals(false to true, came("https://a.com/1"))
    }

    @Test fun aPagesLoadWhereThePersonsIsLedIsUnsure() {
        goes("n1", "https://a.com/f")
        way.sentOn("https://a.com/1")
        way.leads("https://a.com/1")
        assertEquals(false to true, came("https://a.com/1"))
    }

    /** The start of the one that came over another site was taken for that of the other. */
    @Test fun aFormThatIsNamedWhereItStandsIsUnsure() {
        way.requested("https://b.com/1", isForm = true)
        way.requested("https://a.com/f", isForm = true)
        starts("p1", "https://a.com/f")
        starts("p2", "https://b.com/1")
        way.sentOn("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    @Test fun aSiteThatWasHeardIsNoted() {
        goes("p1", "https://a.com/f")
        way.sentOn("https://b.com/1")
        way.sentOn("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** The first file was another load's, so its own is still to come. */
    @Test fun aLoadThatIsLedOnAfterItsFileMayBringAnother() {
        for ((page, app) in listOf("p1" to "n1", "p2" to "n2")) {
            goes(page, "https://a.com/1")
            assertEquals(false to false, came("https://a.com/1"))
            sends(page, "https://a.com/f")
            if (page == "p2") way.ended(page, hasCome = false)
            goes(app, "https://a.com/f")
            assertEquals(false to true, came("https://a.com/f"), page)
            way.over()
            for (load in listOf(page, app)) way.ended(load, hasCome = true)
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** A form leaves the word of its redirect behind, and that is taken for the first one's. */
    @Test fun aSiteThatWasHeardIsNotedBesideAFormsWord() {
        way.requested("https://a.com/form", isForm = true)
        starts("p1", "https://a.com/form")
        sends("p1", "https://a.com/x")
        way.ended("p1", hasCome = false)
        goes("p2", "https://a.com/start")
        for (address in listOf("https://b.com/hop", "https://a.com/f")) way.sentOn(address)
        repeat(2) { way.sentOn("p2", "https://a.com/f") }
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** A page begins many loads, so that the one with the file is forgotten. */
    @Test fun aPageCannotHaveItsLoadForgotten() {
        goes("p0", "https://b.com/1", "https://a.com/f")
        way.ended("p0", hasCome = false)
        val others = List(FixedChoices.downloadWaysKept - 2) { "p of $it" }
        for (load in others) { goes(load, "https://b.com/$load"); way.ended(load, hasCome = false) }
        goes("n1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** The end of one that nobody knows leaves those unsure too that are over. */
    @Test fun nobodysEndLeavesWhatIsOverUnsure() {
        goes("n1", "https://a.com/f")
        way.ended("n1", hasCome = false)
        way.ended("p1", hasCome = false)
        assertEquals(false to true, came("https://a.com/f"))
    }

    @Test fun aFormThatIsLedToItsOwnAddressIsSure() {
        way.requested("https://a.com/f", isForm = true)
        starts("p1", "https://a.com/f")
        sends("p1", "https://a.com/f")
        way.ended("p1", hasCome = false)
        assertEquals(false to false, came("https://a.com/f"))
    }

    /** A page that still loads is led to its own address, and the person's goes elsewhere. */
    @Test fun aWordForAnotherAddressLeavesTheRestSure() {
        goes("p1", "https://b.com/1")
        goes("n1", "https://a.com/f")
        way.sentOn("https://b.com/1")
        assertEquals(true to false, came("https://a.com/f"))
    }

    /** Words that no load is known for are kept up to a limit. One that is dropped may have been anybody's. */
    @Test fun aWordThatIsForgottenLeavesNothingSure() {
        for ((words, load) in listOf(FixedChoices.downloadFormsKept to "n1", FixedChoices.downloadFormsKept + 1 to "n2")) {
            goes(load, "https://a.com/f")
            repeat(words) { way.sentOn("https://b.com/$it") }
            assertEquals((load == "n1") to (load != "n1"), came("https://a.com/f"), "$words")
            way.ended(load, hasCome = false)
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** A form whose start is not told yet may have brought the file, and then the load that stood there is led on. */
    @Test fun aLoadWhoseFileMayBeAnothersStaysUnsure() {
        way.requested("https://b.com/form", isForm = true)
        goes("n1", "https://a.com/1")
        assertEquals(false to true, came("https://a.com/1"))
        starts("p1", "https://b.com/form")
        sends("n1", "https://a.com/2")
        assertEquals(false to true, came("https://a.com/2"))
    }

    /** The engine has the client hear of each redirect first. Where it did not, the word of one load may have gone to another. */
    @Test fun aRedirectThatNobodyHeardOfLeavesNothingSure() {
        goes("n1", "https://a.com/1")
        asked("https://a.com/f")
        way.sentOn("n1", "https://a.com/2")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** Its start was told after the redirect, so nobody knew whose it was. */
    @Test fun nobodysRedirectMayBeAFormsToo() {
        way.requested("https://b.com/1", isForm = true)
        starts("p1", "https://a.com/f")
        way.sentOn("p1", "https://a.com/f")
        way.requested("https://a.com/f", isForm = true)
        way.ended("p1", hasCome = true)
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** All of its redirects are named with the last address. What lay between, only the client has heard. */
    @Test fun aLateStartKnowsTheSitesBetween() {
        for ((between, isAway) in listOf("https://b.com/2" to true, "https://a.com/2" to false)) {
            val load = "n$between"
            asked("https://a.com/1")
            for (address in listOf(between, "https://a.com/f")) way.sentOn(address)
            starts(load, "https://a.com/f")
            repeat(2) { way.sentOn(load, "https://a.com/f") }
            way.ended(load, hasCome = false)
            assertEquals(true to isAway, came("https://a.com/f"), between)
        }
        way.over()
        clock += FixedChoices.downloadFormGrace
        way.requested("https://a.com/1", isForm = true)
        way.sentOn("https://a.com/f")
        starts("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"), "a form")
    }

    /** Of a form that has not started nobody knows where it is. */
    @Test fun aFormWithoutItsStartMayBeAnywhere() {
        asked("https://a.com/f")
        way.requested("https://a.com/form", isForm = true)
        assertEquals(false to true, came("https://a.com/f"))
        way.over()
        clock += FixedChoices.downloadFormGrace
        way.requested("https://a.com/form", isForm = true)
        starts("p1", "https://a.com/form")
        asked("https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
    }

    /** The client hears nothing of some forms, so the word that it heard may be for one whose start is late. */
    @Test fun aFormTakesNobodysWord() {
        way.requested("https://a.com/form", isForm = true)
        starts("p1", "https://a.com/form")
        way.asked("https://a.com/1", isApps = true)
        way.sentOn("https://a.com/f")
        way.sentOn("p1", "https://a.com/f")
        way.ended("p1", hasCome = true)
        starts("n1", "https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
    }

    /** The start after a file is its load's, or that of another link to the same address. */
    @Test fun aStartAfterItsFileMayBeAnothers() {
        asked("https://a.com/f", isApps = false)
        assertEquals(false to false, came("https://a.com/f"))
        starts("p1", "https://a.com/f")
        asked("https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** It is the page's first word of a second load, wherever the first one stands by now. */
    @Test fun aLinkToWhereALoadIsIsAnotherLoad() {
        fun window() = way.asked("https://a.com/1", isApps = false, isInPage = true)
        val f = "https://a.com/f"
        for ((what, goes) in mapOf<String, () -> Unit>(
            "named" to { window(); starts("p1", "https://a.com/1"); way.sentOn("p1", f) },
            "told late" to { window(); way.sentOn(f); starts("p2", f) },
            "nobody's" to { window(); starts("p3", f) },
            "over" to { way.asked(f, isApps = false, isInPage = true); starts("p4", f); way.ended("p4", hasCome = false) },
        )) {
            goes()
            way.leads(f)
            assertEquals(List(2) { false to true }, List(2) { came(f) }, what)
            for (page in listOf("p1", "p2", "p3")) way.ended(page, hasCome = true)
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
        way.asked(f, isApps = false, isInPage = true)
        assertEquals(false to false, came(f))
        way.leads(f)
        assertEquals(false to false, came(f), "after its file")
    }

    /** One that the app did not ask for starts as the app's, and then the page sends a form there. */
    @Test fun aFormIsNoLoadOfTheApps() {
        starts("n1", "https://a.com/f")
        way.requested("https://a.com/f", isForm = true)
        assertEquals(List(2) { false to true }, List(2) { came("https://a.com/f") })
    }

    @Test fun theEndOfALaterOneGivesNoMoreTime() {
        asked("https://a.com/f")
        way.over()
        goes("n2", "https://a.com/2")
        clock += FixedChoices.downloadFormGrace - 1.milliseconds
        way.ended("n2", hasCome = false)
        clock += 1.milliseconds
        assertEquals(null, came("https://a.com/f"))
    }

    /** The page's link and the app's load wait at one address, and one request goes out. */
    @Test fun whatWaitsAtOneAddressIsThePages() {
        way.leads("https://a.com/1")
        way.asked("https://a.com/1", isApps = true)
        way.requested("https://a.com/1", isForm = false)
        assertEquals(List(2) { false to true }, List(2) { came("https://a.com/1") })
    }

    /** Each has a file, and the second one comes while a load of the person's stands at the same address. */
    @Test fun twoLinksToOneAddressAreTwoLoads() {
        repeat(2) { way.leads("https://a.com/f") }
        way.over()
        assertEquals(false to true, came("https://a.com/f"))
        goes("n1", "https://a.com/1", "https://a.com/f")
        starts("p1", "https://a.com/f")
        way.ended("n1", hasCome = false)
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** The app's load is out, and the engine says that a page began what starts there. */
    @Test fun aPagesStartAtTheAppsAddressIsNotThePersons() {
        asked("https://a.com/f")
        starts("p1", "https://a.com/f")
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** The file came before its start, and that start is no new claim. */
    @Test fun aLateStartBelongsToTheLoadWhoseFileHasCome() {
        asked("https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
        starts("n1", "https://a.com/f")
        way.ended("n1", hasCome = false)
        assertEquals(null, came("https://a.com/f"))
    }

    /** The second of the page's loads is answered by a service worker, which leads back from another site. No request of it is seen, and its start is not told yet. */
    @Test fun aRedirectOfNobodysKnownLoadIsNotPutOnAnother() {
        for (isNamed in listOf(true, false)) {
            goes("p1", "https://bank.test/slow")
            way.leads("https://evil.test/worker")
            way.sentOn("https://bank.test/f")
            if (isNamed) way.sentOn("p2", "https://bank.test/f")
            assertEquals(if (isNamed) false to true else null, came("https://bank.test/f"))
            if (isNamed) way.ended("p2", hasCome = false)
            way.ended("p1", hasCome = false)
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** The person wants something else while the page's redirect is on its way to the app. */
    @Test fun aRedirectOfTheLoadBeforeIsNotThePersons() {
        goes("p1", "https://evil.test/bounce")
        way.over()
        asked("https://bank.test/home")
        sends("p1", "https://bank.test/f")
        assertEquals(false to true, came("https://bank.test/f"))
        starts("n2", "https://bank.test/home")
        assertEquals(true to false, came("https://bank.test/home"), "the person's own")
    }

    /** The app's comes in the place of the engine's error page, and a load of the page before goes to the same address. Each has a file. */
    @Test fun theAppsInThePageIsNoSurerThanOthers() {
        asked("http://bank.test/f", isApps = false)
        way.over()
        way.asked("http://bank.test/f", isApps = true, isInPage = true)
        way.leads("http://bank.test/f")
        way.requested("http://bank.test/f", isForm = false)
        assertEquals(listOf(false, false), List(2) { came("http://bank.test/f")!!.first })
    }

    /** It was asked for and called off, or led nowhere. */
    @Test fun whatIsOverLeavesNoClaim() {
        way.asked("https://a.com/p", isApps = true)
        way.over()
        way.requested("https://a.com/p", isForm = false)
        assertEquals(false to true, came("https://a.com/p"))
        clock += FixedChoices.downloadFormGrace
        way.asked("https://a.com/p#here", isApps = true)
        way.over()
        clock += FixedChoices.downloadFormGrace
        assertEquals(null, came("https://a.com/p"))
    }

    /** The first one is still loading, and nobody has to tell the two apart but the engine. */
    @Test fun thePersonsSecondAddressIsSure() {
        for (isToldFirst in listOf(true, false)) {
            val slow = "n$isToldFirst"
            asked("https://a.com/slow")
            if (isToldFirst) starts(slow, "https://a.com/slow")
            way.over()
            way.asked("https://b.com/f", isApps = true)
            if (!isToldFirst) starts(slow, "https://a.com/slow")
            way.requested("https://b.com/f", isForm = false)
            way.ended(slow, hasCome = false)
            assertEquals(true to false, came("https://b.com/f"))
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** A word about a navigation that nobody knows. */
    @Test fun anEndOfNobodysKnownLoadLeavesNothingSure() {
        goes("n1", "https://a.com/f")
        way.ended("n0", hasCome = true)
        assertEquals(false to true, came("https://a.com/f"))
    }

    /** A file that no load is known to have brought is not counted for the one that is open, and leaves that one unsure. */
    @Test fun aFileOfNobodysKnownLoadLeavesNothingSure() {
        goes("n1", "https://a.com/f")
        assertEquals(null, came("https://a.com/other"))
        assertEquals(false to true, came("https://a.com/f"))
    }

    @Test fun itEndsWithItsLoad() {
        goes("n1", "https://a.com/f")
        way.ended("n1", hasCome = true)
        assertEquals(null, came("https://a.com/f"), "a page came")
        for (isIn in listOf(true, false)) {
            fun passes() { clock += FixedChoices.downloadFormGrace - if (isIn) 1.milliseconds else 0.milliseconds }
            val (second, third) = "n2$isIn" to "n3$isIn"
            goes(second, "https://a.com/f")
            way.ended(second, hasCome = false)
            passes()
            assertEquals(if (isIn) true to false else null, came("https://a.com/f"), "the end, $isIn")
            clock += FixedChoices.downloadFormGrace
            asked("https://a.com/f")
            way.over()
            passes()
            assertEquals(if (isIn) true to false else null, came("https://a.com/f"), "another wish, $isIn")
            clock += FixedChoices.downloadFormGrace
            goes(third, "https://a.com/f")
            way.over()
            clock += FixedChoices.downloadFormGrace * 2
            way.ended(third, hasCome = false)
            passes()
            assertEquals(if (isIn) true to false else null, came("https://a.com/f"), "its end was later, $isIn")
            clock += FixedChoices.downloadFormGrace
            asked("https://a.com/f")
            way.over()
            clock += FixedChoices.downloadFormGrace - 1.milliseconds
            way.over()
            if (!isIn) clock += 1.milliseconds
            assertEquals(if (isIn) true to false else null, came("https://a.com/f"), "its first end counts, $isIn")
            clock += FixedChoices.downloadFormGrace
        }
    }

    /** A link that leads nowhere is told of, and nothing else. The engine has one load at a time, so with the end of the next one it is over too. */
    @Test fun whatNeverBeganEndsWithTheNext() {
        way.leads("https://a.com/nowhere")
        goes("p1", "https://a.com/2")
        way.ended("p1", hasCome = false)
        asked("https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
        clock += FixedChoices.downloadFormGrace
        // The one that led nowhere would stand there too.
        asked("https://a.com/nowhere")
        assertEquals(true to false, came("https://a.com/nowhere"), "a second after that end")
    }

    /** One that is dropped for room may still bring a file, and nobody would know it for its own. */
    @Test fun aLoadThatIsForgottenLeavesNothingSure() {
        for (count in listOf(FixedChoices.downloadWaysKept, FixedChoices.downloadWaysKept + 1)) {
            for (number in 1..count) { way.over(); asked("https://a.com/$number") }
            assertEquals((count == FixedChoices.downloadWaysKept) to (count > FixedChoices.downloadWaysKept), came("https://a.com/$count"), "$count")
            way.over()
            clock += FixedChoices.downloadFormGrace
        }
    }

    @Test fun onlySoManyAreKept() {
        for (number in 0..FixedChoices.downloadWaysKept) { way.over(); asked("https://a.com/$number") }
        assertEquals(listOf(null, false to true), listOf(came("https://a.com/0"), came("https://a.com/1")), "the file of the one that is forgotten may be taken for another's")
        clock += FixedChoices.downloadFormGrace
        way.over()
        clock += FixedChoices.downloadFormGrace
        asked("https://a.com/f")
        assertEquals(true to false, came("https://a.com/f"))
    }

    // The walk: all that the engine may tell of loads, in every order.

    /** What is told of a load at its beginning. [isPersons]: the truth, and [isPages]: what the engine says. */
    private enum class Kind(val isPersons: Boolean, val isPages: Boolean, vararg val first: String) {
        Typed(true, false, "asks", "requests"), TypedForAWorker(true, false, "asks"),
        /** After the engine's error page. No page runs there, so nothing of a page stands beside it. */
        InPlace(true, true, "asks in the page", "leads", "requests"),
        Window(false, true, "asks for a page", "leads", "requests"), Link(false, true, "leads", "requests"), LinkForAWorker(false, true, "leads"),
        Form(false, true, "sends"), Reload(false, true, "requests"),
        /** A form that a service worker takes: nobody tells of it before its start. */
        FormForAWorker(false, true),
        /** One that is sent again as it is: the client hears of none of its redirects. */
        FormAsItIs(false, true, "sends"),
    }


    private val ordinary = setOf(Kind.Typed, Kind.TypedForAWorker, Kind.InPlace, Kind.Window, Kind.Link, Kind.LinkForAWorker)

    /** @property path the addresses on its way, the file's at the end. @property isLate its start is told only after the redirects, with the last address. @property words in the order in which they come */
    private class Told(val kind: Kind, val path: List<String>, val isLate: Boolean, val words: List<String>) {
        val isForeign = path.any { WebSource.siteOf(it) != WebSource.siteOf(path[0]) }
        override fun toString() = "$kind over $path${if (isLate) ", told late" else ""}"
    }

    /**
     * Each order of its words that the engine may choose. Its own are start, redirects and end. The client hears of a redirect before or after that, but it has to let one through before the next
     * one, the end or a file can come. A file comes after all redirects. For a site with a service worker a request goes out to each new address, before the server there answers.
     */
    private fun told(kind: Kind, path: List<String>, isLate: Boolean = false): List<Told> =
        (if (path.size > 1) listOf(false, true) else listOf(false)).flatMap { told(kind, path, isLate, isAskedOnward = it) }

    private fun told(kind: Kind, path: List<String>, isLate: Boolean, isAskedOnward: Boolean): List<Told> {
        val after = LinkedHashMap<String, List<String>>()
        for ((at, word) in kind.first.withIndex()) after[word] = kind.first.take(at)
        after["starts"] = kind.first.filter { it.startsWith("asks") }
        var (heard, named) = kind.first.takeLast(1) to "starts"
        for (at in 1 until path.size) {
            after["names $at"] = heard + named
            named = "names $at"
            if (kind == Kind.FormAsItIs) continue
            after["hears $at"] = heard
            heard = listOf("hears $at")
        }
        after["ends"] = heard + named
        after["file"] = if (path.size > 1) heard + named else kind.first.toList()
        if (isLate) after["starts"] = after.getValue("starts") + heard
        val redirect = if (kind == Kind.FormAsItIs) "names" else "hears"
        if (isAskedOnward) for (at in 1 until path.size) {
            after["requests $at"] = listOf("$redirect $at")
            for (word in listOf("$redirect ${at + 1}", "ends", "file")) after[word]?.let { after[word] = it + "requests $at" }
        }
        val all = ArrayList<Told>()
        fun goOn(done: List<String>) {
            if (done.size == after.size) all += Told(kind, path, isLate, done)
            else for ((word, before) in after) if (word !in done && done.containsAll(before)) goOn(done + word)
        }
        goOn(emptyList())
        return all
    }

    /** The client hears of each redirect before it is named, as the engine has done it so far. What is never surer than the truth has to be so in the other order too. */
    private fun heard(kind: Kind, path: List<String>, isLate: Boolean = false) = told(kind, path, isLate).filter { it.isHeardFirst() }
    private fun Told.isHeardFirst() = (1 until path.size).all { "hears $it" !in words || words.indexOf("hears $it") < words.indexOf("names $it") }

    private fun LoadWay<Any>.hears(load: Told, navigation: Any, word: String): LoadWay.Way? {
        val (first, last) = load.path.first() to load.path.last()
        when (word) {
            "asks" -> { over(); asked(first, isApps = true) }
            "asks in the page" -> asked(first, isApps = true, isInPage = true)
            "asks for a page" -> { over(); asked(first, isApps = false, isInPage = true) }
            "leads" -> leads(first)
            "requests", "sends" -> requested(first, isForm = word == "sends")
            "starts" -> started(navigation, if (load.isLate) last else first, load.kind.isPages)
            "ends" -> ended(navigation, hasCome = false)
            "file" -> return came(last)
            else -> {
                val (what, at) = word.split(' ').let { it[0] to load.path[it[1].toInt()] }
                // The engine names a navigation by where it is now.
                when (what) { "hears" -> sentOn(at); "names" -> sentOn(navigation, if (load.isLate) last else at); else -> requested(at, isForm = load.kind == Kind.FormAsItIs) }
            }
        }
        return null
    }

    private fun Told.isSurer(way: LoadWay.Way?) = way != null && (way.isApps && !kind.isPersons || !way.isForeign && isForeign)
    /** All of its beginning was told, [said] words so far, it is at its last address, and its file is still to come. */
    private fun Told.standsAfter(said: Int): Boolean {
        val words = words.subList(0, said)
        return said > 0 && words.containsAll(kind.first.asList()) && "file" !in words && (path.size == 1 || "names ${path.size - 1}" in words)
    }

    /** It is called the person's, and another load stands at the same address, whoever began that. */
    private fun Told.isTaken(way: LoadWay.Way?, loads: List<Told>, said: (Int) -> Int) =
        way != null && way.isApps && loads.withIndex().any { (at, other) -> other !== this && other.path.last() == path.last() && other.standsAfter(said(at)) }

    /** It was led on, and its request for the new address is still to come. */
    private fun Told.isAsking(said: Set<String>) = (1 until path.size).any { at -> "requests $at" in words && "requests $at" !in said && ("hears $at" in said || "names $at" in said) }

    private fun Told.isRight(way: LoadWay.Way?) = way != null && way.isApps == kind.isPersons && way.isForeign == isForeign

    private val own = listOf("https://a.com/1", "https://a.com/f")
    private val another = listOf("https://b.com/1", "https://a.com/f")
    private val between = listOf("https://a.com/1", "https://b.com/1", "https://a.com/f")
    private val paths = listOf(listOf("https://a.com/f"), own, another, between)
    /** To where others only pass, and from where others end. */
    private val crossing = listOf(listOf("https://a.com/1"), listOf("https://a.com/f", "https://a.com/1"), listOf("https://a.com/f", "https://b.com/1"))

    /** The same with other addresses, but for the last one if [isSameEnd]. */
    private fun List<String>.other(number: Int, isSameEnd: Boolean) = mapIndexed { at, address -> if (at == lastIndex && isSameEnd) address else address + number }

    @Test fun anOrdinaryLoadAloneIsAlwaysSure() {
        var count = 0
        for (kind in Kind.entries) for (path in paths) for (isLate in setOf(false, path.size > 1)) for (load in told(kind, path, isLate)) {
            count++
            val way = LoadWay<Any>(clock)
            val said = load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull()
            assertFalse(load.isSurer(said)) { "$load: ${load.words}" }
        }
        for (kind in ordinary) for (path in paths) for (isLate in setOf(false, path.size > 1)) for (load in heard(kind, path, isLate)) {
            val way = LoadWay<Any>(clock)
            assertTrue(load.isRight(load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull())) { "$load: ${load.words}" }
        }
        println("# $count orders of one")
    }

    // What people do all day: the file is known for its page's, and no question comes.

    private fun asksNothing(kind: Kind) {
        for (path in paths) for (isLate in setOf(false, path.size > 1 && kind != Kind.Form)) for (load in heard(kind, path, isLate)) {
            val way = LoadWay<Any>(clock)
            assertTrue(load.isRight(load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull())) { "$load: ${load.words}" }
        }
    }

    @Test fun aLinkAloneIsSure() = asksNothing(Kind.Link)
    @Test fun aFormAloneIsSure() = asksNothing(Kind.Form)

    /** It goes there in its own window, or opens one. */
    @Test fun aScriptsDownloadAloneIsSure() {
        asksNothing(Kind.Link)
        asksNothing(Kind.Window)
    }

    /** The file of the first has come, and its end is told before the second one starts. */
    @Test fun oneRightAfterAnotherToTheSameAddressIsSure() {
        var count = 0
        for (one in daily) for (other in daily) for (path in paths) for (first in heard(one, path).filter(::startsBeforeItsFile)) for (second in heard(other, path)) {
            for (order in rightAfter(first, second)) {
                count++
                assertTrue(areRight(order)) { "$second right after $first: $order" }
            }
        }
        println("# $count orders of one right after another")
        assertTrue(count > 10_000) { "$count" }
    }

    private val daily = listOf(Kind.Link, Kind.Form, Kind.Window)

    /**
     * Something else is wanted while a page still loads: an address, a link or a script. The load before is called off by the engine, and ends without a page. [isEndFirst]: the engine tells that
     * end before the new start. The client hears of each redirect before it is named, as the engine has it.
     */
    private fun beside(first: Told, second: Told, isEndFirst: Boolean, lot: Random): List<Pair<Told, String>> {
        val (old, new) = (first.words - "file") to second.words
        val begun = old.indexOf("starts") + 1
        val order = old.take(begun).mapTo(ArrayList()) { first to it }
        var (at, next) = begun to 0
        while (at < old.size || next < new.size) {
            val mayGoOn = next < new.size && !(new[next] == "file" && at < old.size) && !(isEndFirst && new[next] == "starts" && "ends" in old.drop(at))
            if (at == old.size || mayGoOn && lot.nextBoolean()) order += second to new[next++] else order += first to old[at++]
        }
        return order
    }

    @Test fun whatIsWantedWhileAPageLoadsIsSure() {
        val lot = Random(7)
        val wrong = java.util.TreeMap<String, Int>()
        var (count, surer) = 0 to 0
        val olds = listOf(Kind.Typed, Kind.Link, Kind.Form, Kind.FormAsItIs, Kind.Window).flatMap { kind -> paths.flatMap { heard(kind, it) } }
        val news = listOf(Kind.Typed, Kind.TypedForAWorker, Kind.Link, Kind.Window)
            .flatMap { kind -> paths.flatMap { path -> setOf(false, path.size > 1).flatMap { heard(kind, path.other(2, isSameEnd = false), it) } } }
        for (isEndFirst in listOf(true, false)) repeat(300_000) {
            val (first, second) = olds.random(lot) to news.random(lot)
            val order = beside(first, second, isEndFirst, lot)
            val way = LoadWay<Any>(clock)
            val said = order.mapNotNull { (load, word) -> way.hears(load, load, word) }.singleOrNull()
            count++
            if (second.isSurer(said)) surer++
            if (!second.isRight(said)) wrong.merge("${second.kind}${if (second.isLate) " told late" else ""} while ${first.kind}${if (first.path.size > 1) " led on" else ""}, its end first: $isEndFirst", 1, Int::plus)
        }
        println("# $count orders of what is wanted while a page loads, ${wrong.values.sum()} ask, $surer surer")
        for ((shape, times) in wrong) println("# ASKS $times: $shape")
        assertEquals(0, surer)
        // Only one that is sent on before its start is told, while the redirects of the one before are on their way too.
        assertTrue(wrong.keys.all { " told late " in it }) { "$wrong" }
        assertTrue(wrong.values.sum() < count / 50) { "${wrong.values.sum()} of $count ask" }
    }

    private fun startsBeforeItsFile(load: Told) = load.words.indexOf("starts") < load.words.indexOf("file")

    /** The second begins anywhere after the file of the first, and the engine tells of the two in their order. */
    private fun rightAfter(first: Told, second: Told): List<List<Pair<Told, String>>> {
        val file = first.words.indexOf("file") + 1
        val (before, rest) = first.words.take(file).map { first to it } to first.words.drop(file).map { first to it }
        val all = ArrayList<List<Pair<Told, String>>>()
        fun goOn(done: List<Pair<Told, String>>, rest: List<Pair<Told, String>>, words: List<String>) {
            if (rest.isEmpty() && words.isEmpty()) all += before + done
            if (rest.isNotEmpty()) goOn(done + rest.first(), rest.drop(1), words)
            if (words.isNotEmpty() && (words.first() != "starts" || rest.isEmpty())) goOn(done + (second to words.first()), rest, words.drop(1))
        }
        goOn(emptyList(), rest, second.words)
        return all
    }

    private fun areRight(order: List<Pair<Told, String>>): Boolean {
        val way = LoadWay<Any>(clock)
        return order.filter { (load, word) -> way.hears(load, load, word).let { word == "file" && !load.isRight(it) } }.isEmpty()
    }

    /** An address goes over https first, and nobody answers there. The engine's error page comes, or nothing at all, and then the app asks as the person wrote it. */
    @Test fun whatComesInThePlaceOfATryIsThePersons() {
        for (hasErrorPage in listOf(true, false)) for (isStartFirst in listOf(true, false)) for (path in paths) for (isLate in setOf(false, path.size > 1)) {
            val written = path.toMutableList().also { it[0] = it[0].replace("https:", "http:") }
            for (load in heard(if (hasErrorPage) Kind.InPlace else Kind.Typed, written, isLate)) {
                val (way, secure) = LoadWay<Any>(clock) to Any()
                way.over()
                way.asked(path[0], isApps = true)
                if (isStartFirst) way.started(secure, path[0], isPages = false)
                way.requested(path[0], isForm = false)
                if (!isStartFirst) way.started(secure, path[0], isPages = false)
                way.ended(secure, hasCome = hasErrorPage)
                // It is no new wish, so nothing calls the try off.
                val said = load.words.mapNotNull { if (it == "asks") null.also { way.asked(written[0], isApps = true) } else way.hears(load, load, it) }.singleOrNull()
                assertTrue(load.isRight(said)) { "$load after a try, an error page: $hasErrorPage: ${load.words}" }
            }
        }
    }

    /** The page that is there came by any way, and then the person loads it anew and gets a file. */
    @Test fun whatThePersonLoadsAnewIsTheirs() {
        for (kind in ordinary) for (path in paths) for (before in heard(kind, path)) for (onward in paths) for (isLate in setOf(false, onward.size > 1)) {
            // From the address where the page is.
            val again = listOf(path.last()) + onward.drop(1).map { "$it/2" }
            val way = LoadWay<Any>(clock)
            for (word in before.words) when (word) {
                "file" -> {}
                "ends" -> way.ended(before, hasCome = true)
                else -> assertEquals(null, way.hears(before, before, word))
            }
            val load = heard(Kind.Typed, again, isLate).random(Random(path.size + onward.size))
            assertTrue(load.isRight(load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull())) { "$load: ${load.words} after $before: ${before.words}" }
        }
        for (path in paths) for (load in heard(Kind.Typed, path)) {
            val way = LoadWay<Any>(clock)
            val page = Any()
            way.asked(path[0], isApps = true); way.requested(path[0], isForm = false); way.started(page, path[0], isPages = false); way.ended(page, hasCome = true)
            assertTrue(load.isRight(load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull())) { "$load, each order: ${load.words}" }
        }
    }

    /** One after the other, as soon as all of the first is told. */
    @Test fun aLoadThatIsOverLeavesNoDoubt() {
        for (kinds in ordinary.flatMap { a -> ordinary.map { a to it } }) for (path in paths) for (first in heard(kinds.first, path)) for (isSameEnd in listOf(true, false)) {
            val second = heard(kinds.second, path.other(2, isSameEnd)).first()
            val way = LoadWay<Any>(clock)
            for (load in listOf(first, second)) assertTrue(load.isRight(load.words.mapNotNull { way.hears(load, load, it) }.singleOrNull())) { "$load of $first, ${first.words}, and $second" }
        }
    }

    /** Nobody can tell a form that a worker took, and whose start comes late, from the page's own link. It is the page's all the same. */
    private fun mayStandTogether(loads: List<Told>) = loads.none { it.kind == Kind.FormForAWorker && it.isLate } &&
        (loads.none { it.kind == Kind.InPlace } || loads.all { it.kind == Kind.InPlace || it.kind.isPersons }) &&
        // To the very address of another, and nobody tells of it.
        (loads.none { it.kind == Kind.Reload || it.kind == Kind.FormForAWorker } || loads.flatMap { it.path }.let { it.size == it.toSet().size })

    private fun fails(loads: List<Told>, order: List<String>): Nothing = throw AssertionError("surer than the truth: $loads: $order")

    /** Every order of the words of both. */
    private fun allOrders(one: Told, other: Told): Int {
        val (a, b) = one.words.size to other.words.size
        val loads = listOf(one, other)
        var count = 0
        var turns = (1 shl a) - 1
        while (turns < 1 shl a + b) {
            val way = LoadWay<Any>(clock)
            val next = IntArray(2)
            for (turn in 0 until a + b) {
                val who = if (turns shr turn and 1 == 1) 0 else 1
                val load = loads[who]
                val said = way.hears(load, load, load.words[next[who]++])
                if (load.isSurer(said) || load.isTaken(said, loads) { next[it] }) {
                    val at = IntArray(2)
                    fails(loads, List(a + b) { (if (turns shr it and 1 == 1) 0 else 1).let { who -> "$who ${loads[who].words[at[who]++]}" } })
                }
            }
            count++
            // The next number with as many ones.
            val low = turns and -turns
            val high = turns + low
            turns = ((high xor turns) ushr 2) / low or high
        }
        return count
    }

    /** Of the pairs each 17th, others each day, of those all orders. Every pair takes minutes: for a release and a change of `LoadWay`, with `-Pplain.loadOrders=1`. */
    @Test fun noOrderOfTwoIsSurerThanTheTruth() {
        val each = Integer.getInteger("plain.loadOrders", 17)
        val first = (System.currentTimeMillis() / 86_400_000 % each).toInt()
        val begun = TimeSource.Monotonic.markNow()
        val direct = paths.take(1)
        val count = Kind.entries.parallelStream().mapToInt { a ->
            var (count, pairs) = 0 to 0
            for (b in Kind.entries) for (isSameEnd in listOf(true, false)) for (path in direct + listOf(own, another) + crossing) for (isLate in setOf(false, path.size > 1)) {
                if (path.size == 1 && a > b || path in crossing && isSameEnd) continue
                for (one in told(a, direct.single())) for (other in told(b, if (path in crossing) path else path.other(2, isSameEnd), isLate)) if (mayStandTogether(listOf(one, other)) && pairs++ % each == first) count += allOrders(one, other)
            }
            count
        }.sum()
        println("# $count orders of two in ${begun.elapsedNow()}")
        assertTrue(count > 1_000_000) { "$count" }
    }

    /**
     * Drawn by lot, with the same seeds each time: two that are both sent on, and three. Something else may be wanted in between, and time may pass.
     *
     * Of loads that cross, each at an address where another one has been, a few in ten million are surer all the same: where two starts are told in the other's place, nobody can know.
     *
     * One shape is left out: three loads that end at the very same address, more than a second apart. There the word of one may be forgotten while the file of another is on its way, and it is
     * asked for without a question or with the strict cookies of its own address. And where three end at one address, the client hears of each redirect before it is named, as the engine has it.
     */
    @Test fun noDrawnOrderIsSurerThanTheTruth() {
        val begun = TimeSource.Monotonic.markNow()
        val surer = java.util.concurrent.atomic.LongAdder()
        val count = (1..8).toList().parallelStream().mapToInt { seed ->
            val lot = Random(seed)
            val known = HashMap<Triple<Kind, List<String>, Boolean>, List<Told>>()
            var count = 0
            while (count < 300_000) {
                // Most of what can be mistaken is among three that end at one address. Or two of them do, or each address may be that of any other.
                val (isSameEnd, apart) = lot.nextBoolean() to lot.nextInt(6)
                val loads = List(if (lot.nextInt(4) == 0) 2 else 3) { number ->
                    val path = if (apart == 3) (paths + crossing).random(lot) else paths.random(lot).other(number + 1, isSameEnd && number != apart)
                    val key = Triple(Kind.entries.random(lot), path, path.size > 1 && lot.nextInt(3) == 0)
                    known.getOrPut(key) { told(key.first, key.second, key.third) }.random(lot)
                }
                if (!mayStandTogether(loads)) continue
                val mayPass = loads.groupBy { it.path.last() }.none { it.value.size >= 3 }
                if (!mayPass && !loads.all { it.isHeardFirst() }) continue
                val mayCross = apart == 3 || isSameEnd && apart < 3
                repeat(10) { surer.add(draws(loads, lot, mayPass, mayCross).toLong()); count++ }
            }
            count
        }.sum()
        println("# $count drawn orders in ${begun.elapsedNow()}, $surer that cross are surer than the truth")
        assertTrue(surer.sum() < count / 100_000) { "$surer of $count" }
    }

    /** @return how many files are surer than the truth, where the loads may cross */
    private fun draws(loads: List<Told>, lot: Random, mayPass: Boolean, mayCross: Boolean): Int {
        var surer = 0
        val clock = TestTimeSource()
        val way = LoadWay<Any>(clock)
        val said = loads.map { HashSet<String>() }
        val order = ArrayList<String>()
        val turns = (loads.flatMapIndexed { who, load -> List(load.words.size) { who } } + List(lot.nextInt(3)) { -1 }).shuffled(lot)
        for (who in turns) {
            if (who < 0) {
                // The engine tells of a start that it has begun, and of the file of a load that has ended, in less than that.
                val isQuiet = said.withIndex().none { (at, words) -> words.isNotEmpty() && "starts" !in words || "ends" in words && "file" !in words || loads[at].isAsking(words) }
                if (lot.nextBoolean()) { way.over(); order += "over" } else if (mayPass && isQuiet) { clock += FixedChoices.downloadFormGrace; order += "a second" }
                continue
            }
            val word = loads[who].words[said[who].size]
            val _ = said[who].add(word)
            order += "$who $word"
            val told = way.hears(loads[who], loads[who], word)
            if (loads[who].isSurer(told) || loads[who].isTaken(told, loads) { said[it].size }) { if (mayCross) surer++ else fails(loads, order) }
        }
        return surer
    }

    private companion object { const val HERE = "https://here.test/" }
}
