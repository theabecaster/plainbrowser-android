package com.plainbrowser.core.browsercore

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `contract/vectors/browser/control-rules.json`: which control shows in which state, as the pinned iPhone code answers (docs/development.md,
 * "Files that hold rules as text"). A member, an answer or a part that this reader does not know fails.
 */
class ContractControlRulesTests {
    @Test fun chrome() = compareStates("chrome", ChromeState(), chromeAnswers) { ControlRules(it) }

    @Test fun gallery() = compareStates("gallery", GalleryState(), galleryAnswers) { GalleryRules(it) }

    @Test fun everyPartIsRead() {
        val parts = setOf(
            "_note", "chrome", "gallery", "forward_held", "opens_saved_copy", "close_others_asks", "unread", "visibility", "wording",
            "gallery_list_to_open", "gallery_after_last_card", "intro_unfold_row", "intro_columns",
        )
        assertEquals(parts, rules().keys)
    }

    @Test fun calls() {
        val rules = rules()
        fun Map<String, Any?>.rule() = ControlVisibility.valueOf(kotlinName(getValue("rule").toString()))
        compareContract(rules.list("forward_held"), "shows") { swiftName(ControlRules.forwardHeld(it.rule(), it.on("is_placed"), it.on("finger_on_bar"))) }
        compareContract(rules.list("opens_saved_copy"), "opens") { ControlRules.opensSavedCopy(failures.getValue(it.getValue("error").toString())) }
        assertEquals(failures.keys, rules.list("opens_saved_copy").map { it["error"] }.toSet())
        compareContract(rules.list("close_others_asks"), "asks") { CloseOthersWording.asks(need(it.number("count"))) }
        val visibility = rules.list("visibility")
        compareContract(visibility, "is_visible") { it.rule().isVisible }
        compareContract(visibility, "is_enabled") { it.rule().isEnabled }
        compareContract(visibility, "or_dims") { swiftName(it.rule().dimmingInsteadOfHiding(true)) }
        compareContract(visibility, "or_dims_not") { swiftName(it.rule().dimmingInsteadOfHiding(false)) }
        assertEquals(ControlVisibility.entries.map(::swiftName), visibility.map { it["rule"] })
    }

    @Test fun words() {
        val rules = rules()
        val unread = rules.list("unread")
        fun Map<String, Any?>.given() = MessagesUnread(getValue("given").toString().toInt())
        compareContract(unread, "count") { it.given().count.toString() }
        compareContract(unread, "badge") { it.given().badge }
        compareContract(unread, "dot") { it.given().showsDot }
        compareContract(unread, "spoken") { source(it.given().spoken) }
        compareContract(unread, "spoken_on_more") { source(it.given().spokenOnMore) }
        val wording = rules.list("wording")
        compareContract(wording, "close_all") { source(CloseAllWording.title(need(it.number("count")), it.on("private"))) }
        compareContract(wording, "close_others") { source(CloseOthersWording.title(need(it.number("count")), it.on("private"))) }
        compareContract(wording, "reopen") { source(CloseOthersWording.reopen(need(it.number("count")))) }
    }

    @Test fun theSwitchersCalls() {
        val rules = rules()
        compareContract(rules.list("gallery_list_to_open"), "opens_private") {
            GalleryRules.listToOpen(it["screen_tab_is_private"] as Boolean?, need(it.number("regular")), need(it.number("private")))
        }
        compareContract(rules.list("gallery_after_last_card"), "then") {
            swiftName(GalleryRules.afterLastCard(it.on("screen_tab_still_open"), need(it.number("other_list"))))
        }
    }

    @Test fun theIntro() {
        val rules = rules()
        compareContract(rules.list("intro_unfold_row"), "shows") {
            IntroRules.showsUnfoldRow(
                isPhone = it.on("is_phone"), hasHinge = it.on("has_hinge"), hasVerticalBarEdge = it.on("has_vertical_bar_edge"),
                widthRegular = it.on("width_regular"), heightRegular = it.on("height_regular"),
            )
        }
        fun columns(case: Map<String, Any?>) = IntroRules.columns(
            safe = need(span(case["safe"])), widthRegular = case.on("width_regular"), heightRegular = case.on("height_regular"),
            accessibilityText = case.on("accessibility_text"), safeHeight = case.getValue("safe_height").toString().toDouble(),
            fold = span(case["fold"]), foldActive = case.on("fold_active"),
        )
        compareContract(rules.list("intro_columns"), "words") { text(columns(it)?.words) }
        compareContract(rules.list("intro_columns"), "picture") { text(columns(it)?.picture) }
    }

    private fun rules() = contractFile("control-rules.json")

    private fun span(value: Any?) = value?.toString()?.let { it.substringBefore("...").toDouble()..it.substringAfter("...").toDouble() }
    private fun text(span: ClosedFloatingPointRange<Double>?) = span?.let { "${it.start}...${it.endInclusive}" }

    /** The file has the English of the source, before the plural forms: so it tells which sentence it is. The forms are in [english]. */
    private fun source(text: Localized?) = text?.english?.replace("%lld", String.format(Locale.US, "%,d", text.arguments.firstOrNull() ?: 0))

    /** What Android's errors are called before the rule sees them. The iPhone's own codes stay in the file's `ios_code`. */
    private val failures = mapOf(
        "not connected" to LoadFailure.Offline, "connection lost" to LoadFailure.Offline, "data not allowed" to LoadFailure.Offline,
        "cannot find host" to LoadFailure.NotFound, "DNS lookup failed" to LoadFailure.NotFound, "timed out" to LoadFailure.TimedOut,
        "cannot connect" to LoadFailure.NotAnswering, "roaming off" to LoadFailure.Offline, "call is active" to LoadFailure.Offline,
        "cancelled" to LoadFailure.Other, "bad address" to LoadFailure.BadAddress, "secure connection failed" to LoadFailure.NotPrivate,
        "certificate not trusted" to LoadFailure.NotPrivate, "bad server answer" to LoadFailure.BadResponse,
        "too many redirects" to LoadFailure.RedirectLoop, "another domain" to LoadFailure.Other,
    )

    /** Compares every answer in every case and in every row of the tables. */
    private fun <S : Any, R> compareStates(part: String, new: S, answers: Map<String, (R) -> Any?>, rules: (S) -> R) {
        val file = fields(rules().getValue(part))
        assertEquals(setOf("members", "new", "cases", "tables"), file.keys)
        val members = file.texts("members").associate { it.substringBefore(": ") to it.substringAfter(": ").split(", ") }
        val slots = new.javaClass.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }.associateBy { it.name }
        assertEquals(slots.keys.sorted(), members.keys.sorted(), "the members of the state")
        // The state is a value, so its fields are set on a copy that nobody else has.
        val copy = new.javaClass.methods.first { it.name == "copy\$default" }
        fun state(values: Map<String, String>): S {
            val defaults = arrayOfNulls<Any>(copy.parameterCount)
            defaults[0] = new
            for ((at, type) in copy.parameterTypes.withIndex()) if (at > 0) defaults[at] = when (type) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> -1 // the last ones are the masks: every member as it was
                else -> null
            }
            @Suppress("UNCHECKED_CAST")
            val made = copy.invoke(null, *defaults) as S
            assertEquals(new, made)
            for ((name, value) in values) {
                expect(value in members.getValue(name), "$name=$value is not among the values")
                val slot = slots.getValue(name).apply { isAccessible = true }
                slot.set(made, when (slot.type) {
                    Boolean::class.javaPrimitiveType -> value.toBooleanStrict()
                    Int::class.javaPrimitiveType -> value.toInt()
                    else -> slot.type.enumConstants.first { (it as Enum<*>).name == kotlinName(value) }
                })
            }
            return made
        }
        for ((name, values) in members) assertEquals(new, state(mapOf(name to values[0])), "$name in a new state")

        val first = fields(file.getValue("new"))
        assertEquals(answers.keys.sorted(), first.keys.sorted(), "the answers")
        val wrong = ArrayList<String>()
        val cases = fields(file.getValue("cases"))
        for ((given, theirs) in cases) {
            val values = if (given == "new") emptyMap() else given.split(" ").associate { it.substringBefore("=") to it.substringAfter("=", "true") }
            val differs = theirs.toString().split(" ").filter { it.isNotEmpty() }.associate { it.substringBefore("=") to it.substringAfter("=") }
            expect(answers.keys.containsAll(differs.keys), "$given: $differs")
            val now = rules(state(values))
            for ((name, answer) in answers) {
                val mine = text(answer(now))
                val want = differs[name] ?: first.getValue(name)
                if (mine != want) wrong += "$given: $name is $want, here $mine"
            }
        }
        var rows = 0
        val tables = fields(file.getValue("tables"))
        assertEquals(answers.keys.sorted(), tables.keys.sorted(), "the tables")
        for ((name, answer) in answers) {
            val table = fields(tables.getValue(name))
            val inputs = table.texts("inputs")
            val kinds = table.texts("answers")
            val signs = table.getValue("table").toString()
            assertEquals(inputs.fold(1) { size, input -> size * members.getValue(input).size }, signs.length, "$name's table")
            for ((at, sign) in signs.withIndex()) {
                val values = HashMap<String, String>()
                var rest = at
                for (input in inputs.reversed()) {
                    val all = members.getValue(input)
                    values[input] = all[rest % all.size]
                    rest /= all.size
                }
                val mine = text(answer(rules(state(values))))
                val want = kinds[sign.digitToInt(36)]
                if (mine != want) wrong += "$values: $name is $want, here $mine"
                rows++
            }
        }
        assertEquals(emptyList<String>(), wrong.take(20), "${wrong.size} answers")
        expect(cases.isNotEmpty() && rows > cases.size)
        println("COST contract.$part cases=${cases.size} answers=${answers.size} rows=$rows")
    }

    private fun text(answer: Any?): String = when (answer) {
        is Enum<*> -> swiftName(answer)
        is List<*> -> if (answer.isEmpty()) "none" else answer.joinToString("+") { text(it) }
        else -> answer.toString()
    }

    private val chromeAnswers: Map<String, (ControlRules) -> Any?> = mapOf(
        "isStart" to { it.isStart }, "barShown" to { it.barShown }, "barBesidePill" to { it.barBesidePill },
        "usesPhoneBar" to { it.usesPhoneBar }, "chromeMayHide" to { it.chromeMayHide }, "back" to { it.back },
        "narrowPhoneBar" to { it.narrowPhoneBar }, "forward" to { it.forward }, "forwardInPhoneBar" to { it.forwardInPhoneBar },
        "newTab" to { it.newTab }, "standsForNoTab" to { it.standsForNoTab }, "usesSkinnyBar" to { it.usesSkinnyBar },
        "more" to { it.more }, "tabsSlot" to { it.tabsSlot }, "opensGallery" to { it.opensGallery },
        "tabsSlotIsGrabber" to { it.tabsSlotIsGrabber }, "tabsButton" to { it.tabsButton }, "barGrabber" to { it.barGrabber },
        "galleryHasCards" to { it.galleryHasCards }, "swipeUpOpensGallery" to { it.swipeUpOpensGallery },
        "acceptsBarGestures" to { it.acceptsBarGestures }, "barSwipeSwitchesTabs" to { it.barSwipeSwitchesTabs },
        "offersNewTabCard" to { it.offersNewTabCard }, "pullToRefresh" to { it.pullToRefresh }, "pillReload" to { it.pillReload },
        "reloadFromOrigin" to { it.reloadFromOrigin }, "menuNewTab" to { it.menuNewTab }, "menuNewPrivateTab" to { it.menuNewPrivateTab },
        "menuPreviousTab" to { it.menuPreviousTab }, "menuNextTab" to { it.menuNextTab }, "menuShowAllTabs" to { it.menuShowAllTabs },
        "offersTabUndo" to { it.offersTabUndo }, "menuReopenClosedTab" to { it.menuReopenClosedTab },
        "menuArchivedTabs" to { it.menuArchivedTabs }, "menuCloseTab" to { it.menuCloseTab },
        "menuCloseAllPrivateTabs" to { it.menuCloseAllPrivateTabs }, "menuCloseAllTabs" to { it.menuCloseAllTabs },
        "menuCloseOtherTabs" to { it.menuCloseOtherTabs }, "reload" to { it.reload }, "findOnPage" to { it.findOnPage },
        "reader" to { it.reader }, "savePDF" to { it.savePDF }, "shareAndCopy" to { it.shareAndCopy }, "zoom" to { it.zoom },
        "desktopSite" to { it.desktopSite }, "blockingToggle" to { it.blockingToggle }, "pageAppearanceMenu" to { it.pageAppearanceMenu },
        "pageAppearanceIndicator" to { it.pageAppearanceIndicator }, "translate" to { it.translate }, "print" to { it.print },
        "saveAsPDF" to { it.saveAsPDF }, "fullPage" to { it.fullPage }, "hideItems" to { it.hideItems },
        "showHiddenItems" to { it.showHiddenItems }, "cookieBanners" to { it.cookieBanners }, "favorite" to { it.favorite },
        "readLater" to { it.readLater }, "summarizePage" to { it.summarizePage }, "downloads" to { it.downloads },
        "openInOtherPane" to { it.openInOtherPane }, "paneItems" to { it.paneItems }, "sidePane" to { it.sidePane },
        "historyInSidePane" to { it.historyInSidePane }, "findInSidePane" to { it.findInSidePane },
        "moreNewTabOpensPrivate" to { it.moreNewTabOpensPrivate }, "moreNewTab" to { it.moreNewTab },
        "moreShowAllTabs" to { it.moreShowAllTabs }, "browseForMe" to { it.browseForMe }, "startScreenRecedes" to { it.startScreenRecedes },
        "startShortcuts" to { it.startShortcuts }, "messagesInSidePane" to { it.messagesInSidePane }, "sendInPlain" to { it.sendInPlain },
        "pillMessages.unread" to { it.pillMessages(MessagesUnread(3)) }, "pillMessages.none" to { it.pillMessages(MessagesUnread.none) },
        "moreShowsUnread.unread" to { it.moreShowsUnread(MessagesUnread(3)) },
        "moreShowsUnread.none" to { it.moreShowsUnread(MessagesUnread.none) }, "messagesButton" to { it.messagesButton },
        "messagesButtonSelected" to { it.messagesButtonSelected }, "barRestsForMessages" to { it.barRestsForMessages },
        "resting.shown" to { it.resting(ControlVisibility.Shown) }, "resting.dimmed" to { it.resting(ControlVisibility.Dimmed) },
        "resting.hidden" to { it.resting(ControlVisibility.Hidden) }, "listenToPage" to { it.listenToPage },
        "pillListen.off" to { it.pillListen(ListenFace.Off) }, "pillListen.playing" to { it.pillListen(ListenFace.Playing) },
        "pillListen.paused" to { it.pillListen(ListenFace.Paused) }, "pillPackage.hidden" to { it.pillPackage(PagePackageFace.Hidden) },
        "pillPackage.unsaved" to { it.pillPackage(PagePackageFace.Unsaved) }, "pillPackage.saved" to { it.pillPackage(PagePackageFace.Saved) },
        "siteComments.key" to { it.siteComments(hostKey = "example.com") }, "siteComments.none" to { it.siteComments(hostKey = null) },
        "pillComments" to { it.pillComments },
    )

    private val galleryAnswers: Map<String, (GalleryRules) -> Any?> = mapOf(
        "newTabButton" to { it.newTabButton }, "done" to { it.done }, "reopenClosedTab" to { it.reopenClosedTab },
        "archivedTabs" to { it.archivedTabs }, "closeAllTabs" to { it.closeAllTabs }, "profileSwitcher" to { it.profileSwitcher },
        "newProfile" to { it.newProfile }, "searchTabs" to { it.searchTabs }, "otherDevices" to { it.otherDevices }, "more" to { it.more },
        "reopenToastAfterClose.page" to { it.reopenToastAfterClose(cardHasPage = true) },
        "reopenToastAfterClose.empty" to { it.reopenToastAfterClose(cardHasPage = false) },
    )
}

private fun swiftName(value: Enum<*>) = value.name.replaceFirstChar { it.lowercase() }
private fun kotlinName(name: String) = name.replaceFirstChar { it.uppercase() }
