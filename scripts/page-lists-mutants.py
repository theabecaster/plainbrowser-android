#!/usr/bin/env python3
"""Breaks rules of the screens that list pages one by one and checks that the tests of :ui:feature:sheets notice each (docs/testing.md).

    scripts/page-lists-mutants.py [<words of a break's name> ...]    a build job; "history", "later", "settings"
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

HISTORY, LATER, TRIED, SETTINGS = "HistoryModel.kt", "ReadingListModel.kt", "Tried.kt", "SettingsModel.kt"

BREAKS = [
    ("history: today is 24 hours", HISTORY, "Today -> LocalDate.ofInstant(now.toJavaInstant(), zone).atStartOfDay(zone).toInstant().toKotlinInstant()", "Today -> now - 24.hours"),
    ("history: the last hour is two", HISTORY, "now - 1.hours", "now - 2.hours"),
    ("history: a search is no search", HISTORY, "    val isEmptyHistory get() = isLoaded && !hasHistory", "    val isEmptyHistory get() = isLoaded && days.isEmpty()"),
    ("history: the spaces around a search count", HISTORY, "typed.trim()", "typed"),
    ("history: every letter asks", HISTORY, "readAgain(FixedChoices.historySearchDelay)", "readAgain()"),
    ("history: any row brings more", HISTORY, "!mayHaveMore || row.id != shown.value.days.lastOrNull()?.rows?.last()?.id", "!mayHaveMore"),
    ("history: more is asked for without end", HISTORY, "if (!mayHaveMore || row.id", "if (row.id"),
    ("history: only the row's own visit goes", HISTORY, "day.rows.filter { it.url != row.url }", "day.rows.filter { it.id != row.id }"),
    ("history: a failure is kept quiet", HISTORY, "else shown.update { it.copy(couldNotChange = true) }", "else Unit"),
    ("history: a failure without its screen is lost", HISTORY, "if (isClosed) failure.leave() else shown", "shown"),
    ("history: a failure that was not read is lost", HISTORY, "            failure.leave()\n", ""),
    ("history: two screens say it", HISTORY, "if (isUnread.compareAndSet(true, false)) take()", "if (isUnread.value) take()"),
    ("history: only a list opened later says it", HISTORY, "isUnread.collect { if (isUnread.compareAndSet(true, false)) take() }", "if (isUnread.compareAndSet(true, false)) take()"),
    ("history: a failure handed on is said again", HISTORY, "            told()\n", ""),
    ("history: a delete ends with its screen", HISTORY, "        changing++\n        scope.launch {", "        changing++\n        kotlinx.coroutines.CoroutineScope(scope.coroutineContext + (follows?.takeIf { it.isActive } ?: Job())).launch {"),
    ("history: what was cancelled inside is under way for ever", HISTORY, "                changing--\n", "                if (isDone) changing--\n"),
    ("history: a screen that has gone reads", HISTORY, "changing == 0 && !isClosed", "changing == 0"),
    ("history: whoever was cancelled goes on", TRIED, "    currentCoroutineContext().ensureActive()\n", ""),
    ("history: what was cancelled inside is no failure", TRIED, "catch (_: Exception) {", "catch (stopped: kotlinx.coroutines.CancellationException) { throw stopped } catch (_: Exception) {"),
    ("history: a failed clear is a success", HISTORY, "if (isDone) done()", "done()"),
    ("history: a failure is told for ever", HISTORY, "it.copy(couldNotChange = false)", "it"),
    ("history: an old answer lands on a new one", HISTORY, "        read?.cancel()\n        read = scope.launch {", "        read = scope.launch {"),
    ("history: a failed read is an empty history", HISTORY, "it.copy(days = emptyList(), isLoaded = true, hasFailed = true)", "it.copy(days = emptyList(), isLoaded = true, hasHistory = false)"),
    ("history: once failed, always failed", HISTORY, "isLoaded = true, hasFailed = false, hasHistory = next.second", "isLoaded = true, hasHistory = next.second"),
    ("history: the days stay grouped when rows went", HISTORY, " || visits.subList(0, known) != before", ""),
    ("history: a day is there twice", HISTORY, "if (first.date == last.date)", "if (false)"),
    ("history: an empty title is one", HISTORY, "visit.title?.ifEmpty { null } ?: address", "visit.title ?: address"),
    ("history: a word from the store is not heard", HISTORY, "if (changing == 0 && read?.isActive != true) readAgain()", ""),
    ("history: a word during a read is lost", HISTORY, "while (isOld && changing == 0)", "while (false)"),
    ("history: a word during a delete brings the row back", HISTORY, "if (changing == 0 && read?.isActive != true)", "if (read?.isActive != true)"),
    ("history: the first of two deletes brings the other row back", HISTORY, "if (changing == 0 && !isClosed) readAgain()\n                read?.join()", "readAgain()\n                read?.join()"),
    ("history: a screen that has gone listens on", HISTORY, "        follows?.cancel()\n", ""),
    ("history: the day does not turn", HISTORY, "state.zone != zone || state.today != today(zone)", "state.zone != zone"),
    ("history: the zone does not turn", HISTORY, "state.zone != zone || state.today != today(zone)", "state.today != today(zone)"),
    ("history: every minute reads", HISTORY, "state.isLoaded && (state.zone != zone || state.today != today(zone))", "state.isLoaded"),
    ("later: a page is read again each time", LATER, "!FixedChoices.readingListMarksReadOnOpen || row.isRead", "!FixedChoices.readingListMarksReadOnOpen"),
    ("later: an opened page stays unread", LATER, "if (!FixedChoices.readingListMarksReadOnOpen || row.isRead) return", "if (FixedChoices.readingListMarksReadOnOpen) return"),
    ("later: a second window's date counts", LATER, "store.opened(row.url, date)", "store.setRead(row.id, date)"),
    ("later: a mark brings back a page that has gone", LATER, "change({ it.marked(row.id, !row.isRead) })", "change({ all -> all.without(row.id).run { if (row.isRead) copy(unread = listOf(row.copy(isRead = false)) + unread) else copy(read = listOf(row.copy(isRead = true)) + read) } })"),
    ("later: an answer that was overtaken shows", LATER, "                currentCoroutineContext().ensureActive()\n", ""),
    ("later: a watch that breaks is over", LATER, "!= null) return@launch", "!= null || shown.value.isLoaded) return@launch"),
    ("later: what was missed without a watch stays outside", LATER, "            readAgain()\n            val _ = tried", "            val _ = tried"),
    ("later: a change waits for nobody", LATER, "if (turns.withLock { tried { save() } } == null)", "if (tried { save() } == null)"),
    ("later: a read overtakes a change", LATER, "turns.withLock { tried { store.items(text, FixedChoices.readingListLimit) } }", "tried { store.items(text, FixedChoices.readingListLimit) }"),
    ("later: a failure is kept quiet", LATER, "shown.update { it.copy(couldNotChange = true) }", "Unit"),
    ("later: a failure is told for ever", LATER, "it.copy(couldNotChange = false)", "it"),
    ("later: a page stays where it was", LATER, "        shown.update(show)\n", ""),
    ("later: a failed read is an empty list", LATER, "hasFailed = found == null", "hasFailed = false"),
    ("later: the spaces around a search count", LATER, "typed.trim()", "typed"),
    ("later: every letter asks", LATER, "readAgain(FixedChoices.historySearchDelay)", "readAgain()"),
    ("later: what others save stays outside", LATER, "if (tried { store.changes().collect { readAgain() } }", "if (tried { store.changes().collect { } }"),
    ("later: it follows for ever", LATER, "        follows?.cancel()\n", ""),
    ("later: an empty title is one", LATER, "item.title?.trim()?.ifEmpty { null } ?: address", "item.title ?: address"),
    ("later: www. is a site's name", LATER, """?.removePrefix("www.")""", ""),
    ("settings: a choice before they are read", SETTINGS, "if (engine == (chosen ?: return).searchEngine) return", "if (engine == chosen?.searchEngine) return"),
    ("settings: an address before they are read", SETTINGS, "        if (chosen == null) return null\n", ""),
    ("settings: a failure is kept quiet", SETTINGS, "it.copy(failure = SettingsFailure.NotSaved)", "it"),
    ("settings: a failed read is kept quiet", SETTINGS, "it.copy(failure = SettingsFailure.NotRead)", "it"),
    ("settings: a failure is told for ever", SETTINGS, "it.copy(failure = null)", "it"),
    ("settings: the same choice counts", SETTINGS, "if (engine == (chosen ?: return).searchEngine) return", "if (chosen == null) return"),
    ("settings: a wrong address says nothing", SETTINGS, "it.copy(typedProblem = wrong.problem)", "it"),
    ("settings: a wrong address stays wrong", SETTINGS, "it.copy(typed = address, typedProblem = null)", "it.copy(typed = address)"),
    ("settings: what was typed is forgotten", SETTINGS, "it.copy(typed = address, typedProblem = null)", "it.copy(typedProblem = null)"),
    ("settings: the same words take the fault away", SETTINGS, "if (address != shown.value.address) ", ""),
    ("settings: an empty field is filled again", SETTINGS, "typed ?: customEngine?.template.orEmpty()", "typed?.ifEmpty { null } ?: customEngine?.template.orEmpty()"),
    ("settings: what another window saves is not heard", SETTINGS, "source.current.collect { show() }", "show()"),
    ("settings: it follows for ever", SETTINGS, "follows?.cancel()", "Unit"),
]

sys.exit(mutants.main("page-lists-mutants", BREAKS, {HISTORY: ["HistoryModelTests"], TRIED: ["HistoryModelTests"], LATER: ["ReadingListModelTests"], SETTINGS: ["SettingsModelTests"]}, "ui/feature/sheets", "testDebugUnitTest", "ui/feature/sheets/src/main/kotlin/com/plainbrowser/ui/feature/sheets/"))
