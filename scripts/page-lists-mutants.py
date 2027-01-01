#!/usr/bin/env python3
"""Breaks rules of the screens that list pages one by one and checks that the tests of :ui:feature:sheets notice each (docs/testing.md).

    scripts/page-lists-mutants.py [<words of a break's name> ...]    a build job; "history"
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

HISTORY = "HistoryModel.kt"

BREAKS = [
    ("history: today is 24 hours", HISTORY, "Today -> LocalDate.ofInstant(now.toJavaInstant(), zone).atStartOfDay(zone).toInstant().toKotlinInstant()", "Today -> now - 24.hours"),
    ("history: the last hour is two", HISTORY, "now - 1.hours", "now - 2.hours"),
    ("history: a search is no search", HISTORY, "    val isEmptyHistory get() = isLoaded && !hasHistory", "    val isEmptyHistory get() = isLoaded && days.isEmpty()"),
    ("history: the spaces around a search count", HISTORY, "typed.trim()", "typed"),
    ("history: every letter asks", HISTORY, "readAgain(FixedChoices.historySearchDelay)", "readAgain()"),
    ("history: any row brings more", HISTORY, "!mayHaveMore || row.id != shown.value.days.lastOrNull()?.rows?.last()?.id", "!mayHaveMore"),
    ("history: more is asked for without end", HISTORY, "if (!mayHaveMore || row.id", "if (row.id"),
    ("history: only the row's own visit goes", HISTORY, "day.rows.filter { it.url != row.url }", "day.rows.filter { it.id != row.id }"),
    ("history: a failure is kept quiet", HISTORY, "if (!isDone) shown.update { it.copy(couldNotChange = true) }", "if (false) shown.update { it.copy(couldNotChange = true) }"),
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
    ("history: the first of two deletes brings the other row back", HISTORY, "if (changing == 0) readAgain()\n                read?.join()", "readAgain()\n                read?.join()"),
    ("history: a screen that has gone listens on", HISTORY, "        follows?.cancel()\n", ""),
    ("history: the day does not turn", HISTORY, "state.zone != zone || state.today != today(zone)", "state.zone != zone"),
    ("history: the zone does not turn", HISTORY, "state.zone != zone || state.today != today(zone)", "state.today != today(zone)"),
    ("history: every minute reads", HISTORY, "state.isLoaded && (state.zone != zone || state.today != today(zone))", "state.isLoaded"),
]

sys.exit(mutants.main("page-lists-mutants", BREAKS, {HISTORY: ["HistoryModelTests"]}, "ui/feature/sheets", "testDebugUnitTest", "ui/feature/sheets/src/main/kotlin/com/plainbrowser/ui/feature/sheets/"))
