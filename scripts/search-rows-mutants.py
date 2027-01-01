#!/usr/bin/env python3
"""Breaks the rules of the rows under the search field one by one, in a copy, and checks that the tests notice each: which tabs and pages are offered, what a row does,
what a pick teaches, which row stands nearest the field, and how one list becomes the next (docs/plan/03, P3-09).

scripts/search-rows-mutants.py [part of a name ...]

Runs in the job queue, half a minute for each rule: ask for "app:", "reminder:", "question:", "shell:" or "store:". Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

DATES, REMINDER, REMINDS, QUESTION = "StoredBrowserAsks.kt", "BrowserReminder.kt", "ReminderRow.kt", "BrowserQuestion.kt"
SEARCH, PAGES, TABS, WINDOWS, ROWS, TURN, HISTORY = "WindowSearch.kt", "LocalPages.kt", "OpenTabRows.kt", "WindowRegistry.kt", "SearchRow.kt", "RowTurn.kt", "HistorySearch.kt"

APP = [
    ("app: a private tab's pick is learned", SEARCH, "typed.takeIf { !isPrivate() }", "typed"),
    ("app: tabs are told before there are pages", SEARCH, "pages ?: return", "pages.orEmpty()"),
    ("app: the pages of the text before stay", SEARCH, "        this.typed = typed\n        pages = null\n", "        this.typed = typed\n"),
    ("app: an emptied field still listens", SEARCH, "        typed = null\n        pages = null\n        matches", "        pages = null\n        matches"),
    ("app: a closed field reads on", SEARCH, "        matches = emptyList()\n        local.stop()\n", "        matches = emptyList()\n"),
    ("app: nothing is read ahead", SEARCH, "try { readAhead(profile) }", "try { }"),
    ("app: the reading ahead outlives the field", SEARCH, "        stop()\n        ahead?.cancel()\n", "        stop()\n"),
    ("app: a reading ahead that fails ends the app", SEARCH, "throw stopped } catch (_: Exception) { }", "throw stopped }"),
    ("app: the stored tabs are not asked again", SEARCH, "        typed?.let(::find)\n", ""),
    ("app: the empty tab stays behind", SEARCH, "store.discard(left)", "Unit"),
    ("app: a page that is there goes with the switch", SEARCH, "places.isEmpty(it) && ", ""),
    ("app: a tab that is gone is opened", SEARCH, "val now = tabs?.stillOffered(tab)", "val now: OpenTabSearch.Candidate? = tab"),
    ("app: the other window stays behind", SEARCH, "if (!places.comeForward(home)) places.windowIsGone()", ""),
    ("app: an older read answers too", PAGES, "        asked?.cancel()\n        asked = scope", "        asked = scope"),
    ("app: a broken database ends the app", PAGES, "throw stopped } catch (_: Exception) { null }", "throw stopped }"),
    ("app: a regular field offers private tabs", TABS, "return of(store.tabs(window), isElsewhere = false) +", "return of(store.tabs(window) + store.tabs(window, isPrivate = true), isElsewhere = false) +"),
    ("app: a private field offers regular tabs", TABS, "if (isPrivate) return of(store.tabs(window, isPrivate = true), isElsewhere = false)", ""),
    ("app: another profile's tabs are offered", TABS, "it.id != window && it.profileID == here.profileID", "it.id != window"),
    ("app: the tab on the screen is offered", TABS, "url == null || tab.id in here.panes", "url == null"),
    ("app: the words are folded once", TABS, "            tellIfOthers()\n            fold()\n", "            tellIfOthers()\n"),
    ("app: the rows do not hear of the folded words", TABS, "            tellIfOthers()\n            fold()\n", "            fold()\n"),
    ("app: a closed field folds on", TABS, "        field?.folding?.cancel()\n", ""),
    ("app: the store before folds on", SEARCH, "        leave?.invoke()\n        tabs?.close()\n", "        leave?.invoke()\n"),
    ("app: a window comes forward under its search", WINDOWS, "        clear(activity)\n        activity.comeForward()\n", "        activity.comeForward()\n"),
    ("app: the reminder outlives the first letter", SEARCH, "        reminder?.over()\n", ""),
    ("app: the reminder outlives its field", SEARCH, "        if (!hasLeft) reminder?.fieldClosed()\n", ""),
    ("app: the reminder goes with the view of its field", SEARCH, "    fun end() {\n", "    fun end() {\n        reminder?.fieldClosed()\n"),
    ("app: a view that went closes the field of the next one", SEARCH, "if (!hasLeft) reminder", "reminder"),
    ("app: the reminder closes the field", SEARCH, "                reminder?.picked()\n                return false", "                reminder?.picked()\n                return true"),
    ("reminder: in private too", REMINDS, "if (places.isRegular && ", "if ("),
    ("reminder: in the field of a page", REMINDS, "(places.isFreshSearch || places.isEmpty) && ", ""),
    ("reminder: not in a start's search over a page", REMINDS, "(places.isFreshSearch || places.isEmpty)", "places.isEmpty"),
    ("reminder: it comes into an open field", REMINDS, "    private fun reminderChanged() {\n", "    private fun reminderChanged() {\n        if (isOpen && row == null && trip == Trip.None && reminder.mayShow()) { opened(); places?.changed() }\n"),
    ("reminder: the answer is lost with the view", REMINDS, "if (comesBack && isOpen)", "if (false)"),
    ("reminder: a view that went takes the next one along", REMINDS, "        if (this.places !== places) return\n", ""),
    ("reminder: a field that comes back in private has it", REMINDS, "if (!places.isRegular || row?.isDone", "if (row?.isDone"),
    ("reminder: a closed field counts as open", REMINDS, "        isOpen = false\n        over()", "        over()"),
    ("reminder: a start does not take what was read beside it", REMINDER, "        if (asks == null) asks = early.take(Duration.ZERO)\n", ""),
    ("reminder: another window keeps it", REMINDS, "trip == Trip.None && !reminder.mayShow()) drop()", "trip == Trip.None && !reminder.mayShow()) Unit"),
    ("reminder: it leaves while the question stands", REMINDS, "if (row?.isDone == false && trip == Trip.None && !reminder", "if (row?.isDone == false && !reminder"),
    ("reminder: it asks twice", REMINDS, "row?.isDone != false || trip != Trip.None) return\n        val way", "row?.isDone != false) return\n        val way"),
    ("reminder: an ask that led nowhere is over", REMINDS, "Way.Nowhere -> return\n", "Way.Nowhere -> Trip.List\n"),
    ("reminder: an ask that was answered goes on", REMINDS, "if (way != BrowserQuestion.Way.Nowhere) return reminder.end()", "if (way != BrowserQuestion.Way.Nowhere) return"),
    ("reminder: what Settings asked ends the ask", REMINDS, "        if (!isAskOfRow) return\n", ""),
    ("reminder: an ask whose list opened goes on", REMINDS, "        if (way == BrowserQuestion.Way.List) reminder.end()\n", ""),
    ("reminder: an ask ends before anybody has seen the question", REMINDS, "if (way == BrowserQuestion.Way.List) reminder", "reminder"),
    ("reminder: an ask that nobody saw is over", REMINDS, "if (way != BrowserQuestion.Way.Nowhere) return reminder", "return reminder"),
    ("reminder: a row outlives its ask when nobody was asked", REMINDS, "        reminderChanged()\n        sightChanged()\n", "        sightChanged()\n"),
    ("reminder: a question that reached nobody is never asked again", REMINDS, "Way.Nowhere -> Trip.None", "Way.Nowhere -> Trip.Question"),
    ("reminder: a closed ask goes on", REMINDS, "        drop()\n        reminder.end()\n", "        drop()\n"),
    ("reminder: the list is answered before it opens", REMINDS, "Way.List -> Trip.List\n            BrowserQuestion.Way.Nowhere -> Trip.None", "Way.List -> Trip.Answered\n            BrowserQuestion.Way.Nowhere -> Trip.None"),
    ("reminder: the way back from the list is no answer", REMINDS, "if (trip == Trip.List) trip = Trip.Away", "Unit"),
    ("reminder: a no is a yes", REMINDS, "        if (role != BrowserRole.Held) return drop()\n", ""),
    ("reminder: a yes is not felt", REMINDS, "        places?.changed()\n        places?.isDone()\n", "        places?.changed()\n"),
    ("reminder: a day counts at once", REMINDS, "            wait(FixedChoices.defaultBrowserAskInSight)\n", ""),
    ("reminder: a day counts unseen", REMINDS, " && places?.isInSight == true", ""),
    ("reminder: a second in two halves is one", REMINDS, "        sight?.cancel()\n", ""),
    ("reminder: the second begins anew with every word", REMINDS, "        if (isSeen == (sight != null)) return\n", ""),
    ("reminder: a row whose view went is seen", REMINDS, "        this.places = null\n        sightChanged()\n", "        this.places = null\n"),
    ("reminder: a closed window hears on", REMINDS, "        over()\n        leave()\n", "        over()\n"),
    ("reminder: a phone that cannot choose is asked", REMINDER, "role.value == BrowserRole.Open && asks", "role.value != BrowserRole.Held && asks"),
    ("reminder: what the day changed is not kept", REMINDER, "        timePassed()\n        return role.value == BrowserRole.Open && asks?.mayShow(now())", "        return role.value == BrowserRole.Open && asks?.settled(now())?.mayShow(now())"),
    ("reminder: it goes on after a yes", REMINDER, "if (it == BrowserRole.Held) change(DefaultBrowserAsks::anew)", "Unit"),
    ("reminder: dates that cannot be read end the app", REMINDER, "throw stopped } catch (_: Exception) { null }", "throw stopped }"),
    ("reminder: what is read late counts more than what was closed", REMINDER, "if (asks == null) asks = read", "if (read != null) asks = read"),
    ("reminder: an ask whose days are over stays in every window", REMINDER, "        if (!after.mayShow(now())) tell()\n", ""),
    ("reminder: nobody looks at the day when a window is used", REMINDER, "if (hasBegun) return timePassed()", "if (hasBegun) return"),
    ("reminder: a write that failed is forgotten", REMINDER, "catch (_: Exception) { return false }", "catch (_: Exception) { }"),
    ("reminder: an older write forgets the newer dates", REMINDER, "if (unsaved == next) unsaved = null", "unsaved = null"),
    ("reminder: one write that fails is the last", REMINDER, "catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { return false }", "finally { }"),
    ("question: nobody hears of the list", QUESTION, "            return if (openList()) Way.List else Way.Nowhere", "            val _ = openList()\n            return Way.Nowhere"),
    ("question: a list that is not there opens", QUESTION, "            return if (openList()) Way.List else Way.Nowhere", "            val _ = openList()\n            return Way.List"),
    ("question: a silent no counts as seen", QUESTION, "if (isYes || question.wasShown()) Way.Question else ", ""),
]
SHELL = [
    ("shell: a private tab is completed", ROWS, "if (isPrivate) emptyList() else tabs", "tabs"),
    ("shell: the completion's row stays where it is", ROWS, "if (at <= 0) rows else", "if (true) rows else"),
    ("shell: a completion of another page stands", ROWS, "found.takeIf { isSame }", "found"),
    ("shell: rows move for a completion that is not shown", ROWS, "if (found == null || shown != null) rows else rows(null)", "rows"),
    ("shell: a row that moved keeps its view", TURN, "RowPlace(identity, place).let { here[it] ?: going[it] }", "(shown + leaving).find { row -> at(row).identity == identity }"),
    ("shell: a row on its way out is made anew", TURN, " ?: going[it]", ""),
    ("shell: the list stays scrolled over another first row", TURN, "goesToTop = next.firstOrNull() != shown.firstOrNull()?.let { at(it).identity }", "goesToTop = false"),
    ("shell: each list goes to the top", TURN, "goesToTop = next.firstOrNull() != shown.firstOrNull()?.let { at(it).identity }", "goesToTop = true"),
    ("shell: the first rows fade in", TURN, "fadesIn = shown.isNotEmpty() || leaving.isNotEmpty()", "fadesIn = true"),
]
STORE = [
    ("store: dates that cannot be read begin as for a new Plain", DATES, "if (file.exists()) DefaultBrowserAsks.lost(now) else DefaultBrowserAsks(metAt = now)", "DefaultBrowserAsks(metAt = now)"),
    ("store: a new Plain waits as long as after an ask", DATES, "if (file.exists()) DefaultBrowserAsks.lost(now) else DefaultBrowserAsks(metAt = now)", "DefaultBrowserAsks.lost(now)"),
    ("store: a wait that cannot be read is none", DATES, "isWhole(it.ended, \"notBefore\", it.notBefore) && ", ""),
    ("store: a day that cannot be read is none", DATES, " && isWhole(it.daysSeen, \"seenAt\", it.seenAt)", ""),
    ("store: a broken date beside no count is none", DATES, "fields.containsKey(name) == (count > 0) && ", ""),
    ("store: the day Plain was met is not kept", DATES, ").also(::save)", ")"),
    ("store: the wrong index is read ahead", HISTORY, "count(substr(block, -1)) FROM historyLead_data", "count(*) FROM historyLead_idx"),
    ("store: no search is made ahead", HISTORY, "    val _ = writer.read { HistorySearch.matches(it, HistoryQuery(HistorySearch.AHEAD_TEXT), FixedChoices.maxPageSuggestions) }\n", ""),
    ("store: the search ahead leaves the large index alone", HISTORY, 'AHEAD_TEXT = "zq"', 'AHEAD_TEXT = "z"'),
    ("store: one block is read ahead", HISTORY, "count(substr(block, -1)) FROM historyLead_data", "count(substr(block, -1)) FROM (SELECT block FROM historyLead_data LIMIT 1)"),
]
SETS = [
    (APP, {SEARCH: ["WindowSearchTests"], PAGES: ["LocalPagesTests"], TABS: ["OpenTabRowsTests"], WINDOWS: ["WindowRegistryTests"],
           REMINDER: ["ReminderRowTests"], REMINDS: ["ReminderRowTests"], QUESTION: ["BrowserQuestionTests"]}, "app", "testDevFullDebugUnitTest"),
    (SHELL, {ROWS: ["FoundRowsTests"], TURN: ["RowTurnTests"]}, "ui/shell", "testDebugUnitTest"),
    (STORE, {HISTORY: ["HistorySearchTests"], DATES: ["StoredBrowserAsksTests"]}, "core/storage", "test"),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("search-rows-mutants", rules, tests, module=module, task=task, only=sum(tests.values(), [])) for rules, tests, module, task in chosen], default=1))
