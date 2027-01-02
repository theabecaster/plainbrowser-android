#!/usr/bin/env python3
"""Breaks the rules of the lists one by one, in a copy, and checks that the tests of their module notice each: history and its search, the picks of
the address bar, the Privacy Report, favorites, the reading list, settings, choices for sites, downloads, icons, maintenance, Clear History and Data, and
the pure rules beside them.

scripts/lists-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

RECORDS, RECORDER, READS, SEARCH, PICKS, REPORT = "HistoryRecords.kt", "HistoryRecorder.kt", "HistoryReads.kt", "HistorySearch.kt", "InputHistory.kt", "PrivacyReportRows.kt"

FAVORITES, READING, SETTINGS, STORE, KINDS, CHOICES = "Favorites.kt", "ReadingList.kt", "SettingRows.kt", "SettingsStore.kt", "SiteChoiceKinds.kt", "SiteChoices.kt"
PERMISSIONS, DOWNLOADS, ICONS, UPKEEP = "SitePermissions.kt", "Downloads.kt", "Favicons.kt", "Maintenance.kt"
NOTES = "SuggestionNotes.kt"
CLEARER, MARK, GENERATION, TABLES, KEYS = "BrowsingDataClearer.kt", "ClearMark.kt", "ClearGeneration.kt", "BrowsingDataTables.kt", "SettingKey.kt"

# Name, file, the line as it is, the line broken.
STORAGE = [
    # Pages
    ("page: a visit without a title takes the page's", RECORDS, "title = title ?: known.title, visitCount", "title = title, visitCount"),
    ("page: an old visit is the last one", RECORDS, "maxOf(known.lastVisitedAt, visit.visitedAt)", "visit.visitedAt"),
    ("page: every visit weighs the same", RECORDS, "Frecency.adding(visit.visitedAt, visit.kind.weight, known?.frecency)", "Frecency.adding(visit.visitedAt, to = known?.frecency)"),
    ("page: rebuilt, every visit weighs the same", RECORDS, "row.visitKind(1).weight * minOf", "1.0 * minOf"),
    ("page: of two titles of one moment the last wins", RECORDS, "ORDER BY visitedAt ASC, id DESC", "ORDER BY visitedAt ASC, id ASC"),
    ("page: rebuilt, an untitled visit takes the title", RECORDS, "row.text(3)?.ifEmpty { null }?.let { title = it }", "title = row.text(3)"),
    ("page: an imported visit counts once", RECORDS, "count += standsFor", "count += 1"),
    ("page: an imported visit weighs all it says", RECORDS, "minOf(standsFor, FixedChoices.importVisitWeightCap.toLong())", "standsFor"),
    ("page: an imported visit has no limit", RECORDS, ".coerceIn(1, FixedChoices.importMaxVisitCount)", ".coerceAtLeast(1)"),
    ("page: without visits its picks stay", RECORDS, "                InputHistory.delete(db, url)\n", ""),
    ("page: without a row it gets none", RECORDS, "if (db.changesCount == 0) insert(db, HistoryPlace(url", "if (false) insert(db, HistoryPlace(url"),
    # The recorder
    ("recorder: a deleted page's changes wait on", RECORDER, "queue.after(removal::covers)", "queue.after({ false })"),
    ("recorder: what is told late comes back", RECORDER, "if (removals.none { it.comesTooLate(change, now) }) queue.add(change)", "queue.add(change)"),
    ("recorder: after a delete nothing is told", RECORDER, "return isAfter(date, now) && covers(change)", "return covers(change)"),
    ("recorder: a new clear forgets the ones before", RECORDER, "removals.removeAll(removal::contains)", "removals.clear()"),
    ("recorder: a delete takes other pages", RECORDER, "(url == null || url == page) && isSince(date)", "isSince(date)"),
    ("recorder: a delete takes other sites", RECORDER, "else change.site == site", "else true"),
    ("recorder: a clear takes what is older", RECORDER, "start == null || date >= start", "true"),
    ("recorder: a part cleared takes waiting titles", RECORDER, "start == null && (url == null || url == change.url)", "(url == null || url == change.url)"),
    ("recorder: a title of a gone visit names the page", RECORDER, "                if (db.changesCount == 0) return\n", ""),
    ("recorder: a title names visits near its own", RECORDER, "WHERE url = ? AND visitedAt = ?", "WHERE url = ? AND abs(julianday(visitedAt) - julianday(?)) < 1e-6"),
    ("recorder: a pick brings an ended page back", RECORDER, "if (!isOfEndedPage(db, change)) apply(db, change)", "apply(db, change)"),
    ("recorder: a pick needs a page after any delete", RECORDER, "it.isOfPart && it.isAfter(change.date, now)", "true"),
    ("recorder: an old pick is gone with its page there", RECORDER, 'fetchOne(arguments(change.url)) { true } == null', 'fetchOne(arguments(change.url)) { true } != false'),
    ("recorder: a visit keeps the id it was read with", RECORDER, "visit.copy(id = null)", "visit"),
    ("recorder: a list of trackers may change", RECORDER, "trackers.toList()", "trackers"),
    ("recorder: a clock set back stops history", RECORDER, "date > now || (date <= at && at <= now)", "date > now || date <= at"),
    ("recorder: a date to come is new", RECORDER, "date > now || (date <= at && at <= now)", "date <= at && at <= now"),
    ("recorder: every delete takes a place", RECORDER, "            removals.removeAll(removal::contains)\n", ""),
    ("recorder: a delete stands for one of another page", RECORDER, "(url == null || url == older.url) &&", ""),
    ("recorder: a part stands for all", RECORDER, "(start == null || (older.start != null && start <= older.start))", "true"),
    ("recorder: deletes are remembered without end", RECORDER, "if (removals.size > FixedChoices.historyRemovalsKept) removals.removeAt(0)", ""),
    ("recorder: a title names the oldest visit", RECORDER, "ORDER BY visitedAt DESC LIMIT 1", "ORDER BY visitedAt LIMIT 1"),
    ("recorder: an empty title counts", RECORDER, "            if (change.title.isEmpty()) return\n", ""),
    ("recorder: a deleted page's picks stay", RECORDER, "            InputHistory.delete(db, url)\n", ""),
    ("recorder: nobody hears of new trackers", RECORDER, "trackersWritten.update { it + 1 }", "Unit"),
    ("recorder: every batch is one of trackers", RECORDER, "if (changes.any { it is HistoryChange.Trackers }) ", ""),
    ("recorder: a deleted page's site stays", RECORDER, "PrivacyReportSite.ofPage(url)?.let { PrivacyReportRows.delete(db, it) }", ""),
    ("recorder: a clear leaves the picks", RECORDER, '"historyVisit", "historyPlace", "inputHistory", "trackerBlock")', '"historyVisit", "historyPlace", "trackerBlock")'),
    ("recorder: a clear leaves words in the index", RECORDER, "                emptyIndexes(db)\n", ""),
    ("recorder: a part cleared leaves the report", RECORDER, 'db.execute("DELETE FROM trackerBlock WHERE lastBlockedAt >= ?", arguments(start))', ""),
    ("recorder: a part cleared leaves the picks", RECORDER, 'db.execute("DELETE FROM inputHistory WHERE lastUsedAt >= ?", arguments(start))', ""),
    ("recorder: a part cleared leaves the pages", RECORDER, "for (page in pages) HistoryPlace.rebuild(db, page)", ""),
    # Reads
    ("reads: the oldest visits come first", READS, '''ORDER BY "visitedAt" DESC LIMIT ?''', '''ORDER BY "visitedAt" LIMIT ?'''),
    ("reads: found visits come in any order", READS, "ORDER BY v.visitedAt DESC LIMIT ?", "LIMIT ?"),
    ("reads: a page counts for each spelling", READS, "distinctBy { AddressBarSuggestions.addressKey(it.url) }", "distinctBy { it.url }"),
    ("reads: a visit without a title has none", READS, "?: titles[it.url]", ""),
    ("reads: known hosts are any", READS, "FROM historyPlace ORDER BY frecency DESC LIMIT ?", "FROM historyPlace LIMIT ?"),
    ("reads: no visits are all visits", READS, "Int): List<HistoryVisit> = if (limit <= 0) emptyList() else", "Int): List<HistoryVisit> ="),
    ("reads: no found visits are all visits", READS, "    if (limit <= 0) return emptyList()\n", ""),
    ("reads: no hosts are all hosts", READS, "if (limit <= 0) emptySet() else", ""),
    # The search
    ("search: a stale letter reads on", SEARCH, "    return writer.read { db ->\n        AddressBarCandidates(HistorySearch.candidates(db, query, historyLimit), FavoriteSearch(db, query).matches(), readingListMatches(db, query, historyLimit))\n    }\n",
        "    return kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { writer.read { db ->\n        AddressBarCandidates(HistorySearch.candidates(db, query, historyLimit), FavoriteSearch(db, query).matches(), readingListMatches(db, query, historyLimit))\n    } }\n"),
    ("search: the walk has no end", SEARCH, "val scan = FixedChoices.addressWalkScan * limit", "val scan = 1_000_000"),
    ("search: a letter reads far too much", SEARCH, "const val FIRST_FETCH = 2", "const val FIRST_FETCH = 200"),
    ("search: the site is not looked for", SEARCH, "siteMatch(db, query)?.let {", "siteMatch(db, query)?.takeIf { false }?.let {"),
    ("search: a picked page stands twice", SEARCH, "val known = pages[key]", "val known = null as PageCandidate?"),
    ("search: a picked page comes last", SEARCH, "maxOf(known.adaptiveUse ?: 0.0, picked.adaptiveUse ?: 0.0)", "null"),
    ("search: variants shorten the list", SEARCH, "if (pages.size >= limit || rows.size < fetch)", "if (true)"),
    ("search: variants are pages", SEARCH, "rows.distinctBy { AddressBarSuggestions.addressKey(it.url) }", "rows"),
    ("search: an address start is no better", SEARCH, "if (rows.size >= fetch) return rows\n", "if (true) return byFrecency(otherRows(db, \"historyRanked\", pattern, null, fetch))\n"),
    ("search: a page is found by both walks", SEARCH, '''ESCAPE '\\\\') IS NOT 1"''', '''ESCAPE '\\\\') IS NOT 2"'''),
    ("search: one letter finds titles", SEARCH, "val leadsOnly = query.matchesAddressesOnly", "val leadsOnly = false"),
    ("search: a step's last pages are left out", SEARCH, "if (end > last) rows + tail(last + 1..end) else rows", "rows"),
    ("search: no way out", SEARCH, "if (read < scan) return byFrecency(rows)", "if (read <= scan) return byFrecency(rows)"),
    ("search: a range ends before a capital", SEARCH, "'A'.code -> '['.code\n", ""),
    ("search: a range ends in a surrogate", SEARCH, "0xD800 -> 0xE000\n", ""),
    # Picks
    ("picks: the case counts", PICKS, "HistoryQuery(input).inputKey", "input"),
    ("picks: an old habit never fades", PICKS, "useCount * ${FixedChoices.inputHistoryPickRetention} + 1", "useCount + 1"),
    ("picks: the weakest come first", PICKS, "ORDER BY use DESC", "ORDER BY use"),
    ("picks: only the same text finds them", PICKS, "arguments(key, key + LAST_CODE_POINT,", "arguments(key, key + ' ',"),
    ("picks: they have no title", PICKS, "it.text(2), it.doubleOrNull(3)", "null, it.doubleOrNull(3)"),
    # The report
    ("report: an old day shows", REPORT, "WHERE day >= ? GROUP BY", "WHERE ? IS NOT NULL GROUP BY"),
    ("report: a tracker counts each day", REPORT, "count(DISTINCT $counted)", "count($counted)"),
    ("report: the fewest come first", REPORT, "ORDER BY n DESC, $name ASC", "ORDER BY n, $name ASC"),
    ("report: today's old ones go", REPORT, "WHERE day < ?", "WHERE day <= ?"),
    ("report: what waits is missing", REPORT, "    history.flush()\n", ""),
    ("report: a later clear misses a tracker seen again", REPORT, "max(lastBlockedAt, excluded.lastBlockedAt)", "lastBlockedAt"),
    # Favorites
    ("favorite: a page twice", FAVORITES, "    Favorite.of(db, url)\n        ?: Favorite.insert", "    Favorite.insert"),
    ("favorite: a new one comes first", FAVORITES, "COALESCE(MAX(position) + 1, 0)", "0"),
    ("favorite: a delete leaves a gap", FAVORITES, "    Favorite.deleteByKey(db, id)\n    renumber(db, favoriteIDs(db))", "    Favorite.deleteByKey(db, id)"),
    ("favorite: a delete by address leaves a gap", FAVORITES, "arguments(url))\n    renumber(db, favoriteIDs(db))", "arguments(url))"),
    ("favorite: a move forgets the rows further up", FAVORITES, "after.firstNotNullOfOrNull { before", "after.take(1).firstNotNullOfOrNull { before"),
    ("favorite: a move ends above its row", FAVORITES, "?.plus(1) ?: 0", " ?: 0"),
    ("favorite: an equal list comes again", FAVORITES, ".distinctUntilChanged()", ""),
    ("favorite: no limit", FAVORITES, "kept.size >= limit && found.key !in kept", "false"),
    ("favorite: variants count at the limit", FAVORITES, "kept.size >= limit && found.key !in kept", "kept.size >= limit"),
    ("favorite: the cut takes the top hit", FAVORITES, "        if (isCut) keepTopHit(narrow, lead)\n", ""),
    ("favorite: the cut takes the site", FAVORITES, "        if (site in kept) return\n", "        if (site.isNotEmpty()) return\n"),
    ("favorite: no order by use", FAVORITES, "compareByDescending<Found> { it.page.frecency ?: Double.NEGATIVE_INFINITY }.thenBy(Found::position)", "compareBy(Found::position)"),
    ("favorite: a variant lends no title", FAVORITES, "        if (known.page.title.isNullOrEmpty()) known.page", "        if (false) known.page"),
    ("favorite: other letters are left out", FAVORITES, """ OR $text GLOB '*[^ -~]*' OR instr(f.url, '%') > 0)\"""", """)\""""),
    ("favorite: other first letters are left out", FAVORITES, """Condition("(${it.sql} OR f.url GLOB '*[^ -~]*' OR instr(f.url, '%') > 0)", it.values)""", "it"),
    ("favorite: LIKE's own signs count", FAVORITES, 'words.map { "%" + HistoryQuery.escaped(it) + "%" }', 'words.map { "%" + it + "%" }'),
    ("favorite: known hosts go without", READS, "(pages + Favorite.inOrder(db).map { it.url })", "pages"),
    # The reading list
    ("reading: a longer save undoes a later one", READING, "= saves.withLock {", "= run {"),
    ("reading: a limit below nothing is none", READING, "if (limit <= 0) return emptyList()\n", "if (limit == 0) return emptyList()\n"),
    ("saved: a save again stays read", READING, "addedAt = date, readAt = null,", "addedAt = date,"),
    ("saved: a save again stays in its place", READING, "excerpt = page.excerpt ?: known.excerpt, addedAt = date", "excerpt = page.excerpt ?: known.excerpt"),
    ("saved: a save again loses the title", READING, "?.ifEmpty { null } ?: known.title", "?.ifEmpty { null }"),
    ("saved: a save again loses the copy", READING, "if (packed == null) known.copyLength else", "if (packed == null) null else"),
    ("saved: a share comes twice", READING, "?.takeIf { it.addedAt > date - 1.milliseconds }", "?.takeIf { false }"),
    ("saved: an old one swallows a share", READING, "?.takeIf { it.addedAt > date - 1.milliseconds }", ""),
    ("saved: the read ones come first", READING, "ORDER BY r.readAt IS NOT NULL, r.readAt DESC", "ORDER BY r.readAt IS NULL, r.readAt DESC"),
    ("saved: it is read again", READING, "WHERE url = ? AND readAt IS NULL", "WHERE url = ?"),
    ("saved: any packing is taken", READING, "if (packed.firstOrNull() != DEFLATE)", "if (packed.isEmpty())"),
    ("saved: a read one is marked in the address bar", READING, "isSaved = it.long(2) == 1L", "isSaved = true"),
    # Settings
    ("setting: all are written", SETTINGS, "if (known[key] != text) key.write(db, text)", "key.write(db, text)"),
    ("setting: a wrong type is no damage", SETTINGS, " else isDamaged = true", ""),
    ("setting: the old name of Left is lost", SETTINGS, 'if (texts[SettingKey.TabLayout] == "sideTabs") TabLayout.Left else ', ""),
    ("setting: a list is not sorted", SETTINGS, "lines - line).sorted()", "lines - line)"),
    ("setting: a choice counts once it is written", STORE, "        tell { onTheirWay += mine }\n", ""),
    ("setting: one that failed stays", STORE, " finally { tell { onTheirWay -= mine } }", " finally { }"),
    ("setting: a choice waits for the one before", STORE, "onTheirWay.fold(it)", "onTheirWay.take(1).fold(it)"),
    ("setting: a written one is not there", STORE, "                        stored = it\n", ""),
    ("setting: one's own engine is on offer once it is written", STORE, "next.searchEngine.takeIf { it.isCustom } ?: customEngine", "customEngine"),
    # Choices for sites
    ("suggestion: what nobody has read is known", NOTES, "MutableStateFlow<DarkPagesSuggestionRecord?>(null)", "MutableStateFlow<DarkPagesSuggestionRecord?>(DarkPagesSuggestionRecord())"),
    ("suggestion: what comes before the read is lost", NOTES, "early.fold(stored) { record, change -> change(record) }", "stored"),
    ("suggestion: an early change is not written", NOTES, "put(stored, early.fold", "put(early.fold(stored) { record, change -> change(record) }, early.fold"),
    ("suggestion: a second read starts anew", NOTES, "                if (state.value != null) return@synchronized\n", ""),
    ("suggestion: nothing is written", NOTES, "if (after != before) writes.add(after)", ""),
    ("suggestion: a damaged answer is one", NOTES, "lines.size == 4 && lines[1]", "lines.size >= 4 && lines[1]"),
    ("suggestion: a damaged answer loses the session", NOTES, "lines[0].toIntOrNull() ?: 0", "if (state == null) 0 else lines[0].toIntOrNull() ?: 0"),
    ("suggestion: a clear takes it", TABLES, "    clearSitePermissions(db)\n", "    clearSitePermissions(db)\n    db.execute(\"DELETE FROM androidHints\")\n"),
    ("suggestion: a clear leaves the site in memory", NOTES, "else state.value = known", "else state.value = state.value"),
    ("suggestion: a clear leaves the stored site", NOTES, "else if (encode(next) != stored) HintKey", "else if (false) HintKey"),
    ("suggestion: a clear leaves a damaged record", NOTES, "encode(next) != stored", "next != decode(stored)"),
    ("suggestion: a clear leaves what is no text", NOTES, "HintKey.PageAppearanceSuggestion.remove(db)", "Unit"),
    ("suggestion: a clear before the read is forgotten", NOTES, "val next = known ?: decode(stored).withoutSite()", "val next = known ?: decode(stored)"),
    ("suggestion: a failed write brings the site back", NOTES, "writes.startAfter({ true })", "writes.startAfter({ false })"),
    ("choice: a zoom is taken as it is", KINDS, "?.let(PageZoom::nearestStep)", ""),
    ("choice: a zoom without end is one", KINDS, ".takeIf(Double::isFinite)", ".takeIf { true }"),
    ("choice: actual size is a choice", KINDS, "?.takeIf { it != PageZoom.ACTUAL_SIZE }", ""),
    ("choice: actual size is stored", CHOICES, "zoom.takeIf { it != PageZoom.ACTUAL_SIZE }", "zoom"),
    ("choice: a zoom of another type is one", KINDS, "if (row.type(0) != ColumnType.REAL && row.type(0) != ColumnType.INTEGER) null", "if (false) null"),
    ("choice: the hidden items' order is lost", KINDS, "ORDER BY changed, site", "ORDER BY changed DESC, site"),
    ("choice: the stored one wins", CHOICES, "edits.entries.fold(stored) { all, (site, value) -> kind.with(all, site, value) }", "stored"),
    ("choice: the site pushed out stays stored", CHOICES, "(setOf(site) + (before.keys - after.keys))", "setOf(site)"),
    ("choice: one that fails holds up the others", CHOICES, "for (change in last) { val _ = runCatching { writer.write { db -> kind.write(db, change.site, change.value, change.date) } } }", ""),
    ("choice: a clear is read over", CHOICES, "        edits.clear()\n        isLoaded = true\n", "        edits.clear()\n"),
    ("choice: a clear loses what comes meanwhile", CHOICES, "writes.startAfter({ true }) { database().writer.write(kind::clear) }.also { state.value = kind.none }",
        "state.run { value = kind.none }.let { writes.startAfter({ true }) { database().writer.write(kind::clear) } }"),
    ("choice: heard of before it is written", CHOICES, "        val date = pauses.clock()\n", "        state.value = next\n        val date = pauses.clock()\n"),
    ("choice: a kind that fails ends the clear", CHOICES, "        } catch (error: Exception) {\n            error\n        }", "        } catch (error: Exception) {\n            throw error\n        }"),
    ("choice: a kind that fails is passed over", CHOICES, "    failures.firstOrNull()?.let { throw it }\n", ""),
    ("choice: the second read asks all again", CHOICES, "load(all - ofFirstPage.toSet())", "load(all)"),
    ("choice: an old answer outlives a clear", PERMISSIONS, "    if (clears != null && permissionClears.get() != clears) return@write\n", ""),
    # Downloads and icons
    ("download: the newest first", DOWNLOADS, 'ORDER BY "finishedAt"', 'ORDER BY "finishedAt" DESC'),
    ("download: a private one is kept", DOWNLOADS, "if (isPrivate || isHandedOff) null", "if (isHandedOff) null"),
    ("download: a handed-off one is kept", DOWNLOADS, "if (isPrivate || isHandedOff) null", "if (isPrivate) null"),
    ("download: another app's file is deleted", DOWNLOADS, "found == SystemFile(fileNumber, owner, fileName, bytes)", "found == SystemFile(fileNumber, found.owner, fileName, bytes)"),
    ("download: a file of another size is deleted", DOWNLOADS, "found == SystemFile(fileNumber, owner, fileName, bytes)", "found == SystemFile(fileNumber, owner, fileName, found.bytes)"),
    ("download: a file of another name is deleted", DOWNLOADS, "found == SystemFile(fileNumber, owner, fileName, bytes)", "found == SystemFile(fileNumber, owner, found.name, bytes)"),
    ("icon: capitals make another host", ICONS, "val host: String = host.lowercase()", "val host: String = host"),
    ("icon: a late one replaces", ICONS, "INSERT OR IGNORE INTO favicon", "INSERT OR REPLACE INTO favicon"),
    ("icon: one that was there counts as stored", ICONS, "            db.changesCount > 0\n", "            true\n"),
    # Maintenance
    ("upkeep: always due", UPKEEP, "now - last < FixedChoices.maintenanceInterval) null", "now < last) null"),
    ("upkeep: a clock set back waits", UPKEEP, "last != null && last <= now && now - last", "last != null && now - last"),
    ("upkeep: the clock is read too early", UPKEEP, """): MaintenanceReport? = maintenance.run {
    if (maintenance.isDue(on)) {
        try {
            maintenance.compact(on, proceed)
        } catch (error: DatabaseException) {
            if (error.isClosedForGood) throw error
            WriteFailures.note(WriteSites.storageCompact, error)
        }
    }
    // In its turn, so that a caller who waited does not see the other's pass as one in a time to come.
    val now = clock()
    val last = lastMaintenance(on)
    if (last != null && last <= now && now - last < FixedChoices.maintenanceInterval) null else maintain(now, on = on, proceed = proceed)
}
""", """): MaintenanceReport? = clock().let { now -> maintenance.run {
    if (maintenance.isDue(on)) {
        try {
            maintenance.compact(on, proceed)
        } catch (error: DatabaseException) {
            if (error.isClosedForGood) throw error
            WriteFailures.note(WriteSites.storageCompact, error)
        }
    }
    // In its turn, so that a caller who waited does not see the other's pass as one in a time to come.
    val last = lastMaintenance(on)
    if (last != null && last <= now && now - last < FixedChoices.maintenanceInterval) null else maintain(now, on = on, proceed = proceed)
} }
"""),
    ("upkeep: what waits is not written first", UPKEEP, "history.afterFlush { on.write { db -> prune(db, now, maxPlaces, maxAge, proceed) } }", "on.write { db -> prune(db, now, maxPlaces, maxAge, proceed) }"),
    ("upkeep: the most used pages go", UPKEEP, "ORDER BY frecency LIMIT ?", "ORDER BY frecency DESC LIMIT ?"),
    ("upkeep: old pages count at the limit", UPKEEP, "- expired.size - maxPlaces", "- maxPlaces"),
    ("upkeep: a page leaves its picks", UPKEEP, 'listOf("historyPlace", "historyVisit", "inputHistory")', 'listOf("historyPlace", "historyVisit")'),
    ("upkeep: a page leaves its visits", UPKEEP, 'listOf("historyPlace", "historyVisit", "inputHistory")', 'listOf("historyPlace", "inputHistory")'),
    ("upkeep: the first pass ages nothing", UPKEEP, "if (aged == null) 1.0", "if (aged == null) 0.0"),
    ("upkeep: a pass cut short ages twice", UPKEEP, "    note(db, SettingKey.PicksAged, now)\n", ""),
    ("upkeep: the first own ageing forgets the last pass", UPKEEP, " ?: date(db, SettingKey.LastMaintenance)", ""),
    ("upkeep: a pass that is not done counts", UPKEEP, "    val aged = date", "    note(db, SettingKey.LastMaintenance, now)\n    val aged = date"),
    ("upkeep: a pass is never noted", UPKEEP, "    on.write { note(it, SettingKey.LastMaintenance, now) }\n", ""),
    ("upkeep: a time without end is one", UPKEEP, "?.takeIf(Double::isFinite)", "?.takeIf { true }"),
    ("upkeep: compacts what is done", UPKEEP, "if (isDue()) compact()", "compact()"),
    ("upkeep: icons stay", UPKEEP, "arguments(now - FixedChoices.faviconMaxAge)", "arguments(now - FixedChoices.faviconMaxAge * 2)"),
    ("upkeep: each ask compacts", UPKEEP, "        if (!isWaiting.compareAndSet(false, true)) return\n", ""),
    ("upkeep: compacts once in a process", UPKEEP, "                    isWaiting.set(false)\n", ""),
    ("upkeep: the index of tabs is not made anew", UPKEEP, """        db.execute("INSERT INTO tabSearch(tabSearch) VALUES('rebuild')")\n""", ""),
    ("upkeep: what is owed is forgotten", UPKEEP, "    if (maintenance.isDue(on)) {", "    if (false) {"),
    ("upkeep: a full disk ends all upkeep", UPKEEP, "if (error.isClosedForGood) throw error\n", "throw error\n"),
    ("upkeep: what is done is owed", UPKEEP, "        SettingKey.CompactionDue.delete(db)\n", ""),
    ("upkeep: the log stays", UPKEEP, "db.checkpoint(CheckpointMode.TRUNCATE)", "Unit"),
    ("upkeep: temporary data goes to files", UPKEEP, 'db.execute("PRAGMA temp_store = DEFAULT")', 'db.execute("PRAGMA temp_store = FILE")'),
    ("upkeep: a clear owes nothing", RECORDER, "                emptyIndexes(db)\n                DatabaseMaintenance.noteDue(db)", "                emptyIndexes(db)"),
    # Clear History and Data
    ("clear: the suggestion's site waits for what can fail", CLEARER, "        val _ = tried { suggestion.forgetSite() }\n", ""),
    ("clear: the suggestion's part does nothing", CLEARER, "            suggestion.forgetSite()\n            databases", "            databases"),
    ("clear: the suggestion's site is not owed by History", CLEARER, "        turn.withLock { val _ = tried { owe(ClearPart(Kind.Suggestion)) } }\n", ""),
    ("clear: History's debt takes an earlier one's place", CLEARER, "owed?.mark ?: ClearMark(clock(), emptyList())", "ClearMark(clock(), emptyList())"),
    ("clear: History's debt counts twice", CLEARER, "if (part !in mark.parts) ", ""),
    ("clear: History's debt hides a damaged one", CLEARER, "        if (owed != null && owed.mark == null) return\n", ""),
    ("clear: a copied picture stays", CLEARER, "Kind.CopiedPicture -> elsewhere.deleteCopiedPicture(end)", "Kind.CopiedPicture -> Unit"),
    ("clear: a later copy goes too", CLEARER, "elsewhere.deleteCopiedPicture(end)", "elsewhere.deleteCopiedPicture(null)"),
    ("clear: a failed beginning still runs", CLEARER, "            report()\n            return@alone false\n", "            return@alone false\n"),
    ("clear: what came after a failed one counts no more", CLEARER, "if (isRunning && !tried", "if (!tried"),
    ("clear: the files of the tabs are done before the websites", CLEARER, "kind != Kind.TabFiles || left.none { it.kind == Kind.WebsiteData }", "true"),
    ("clear: a damaged failed one takes what came later", CLEARER, "if (isRunning) null else failedBy(file, lastStart)", "null"),
    ("clear: a mark from a clock ahead takes all", CLEARER, "if (lastStart != null && date in lastStart..now) date else minOf(date, now, lastStart ?: now)", "date"),
    ("clear: an old mark counts from the last start", CLEARER, "minOf(date, now, lastStart ?: now)", "minOf(now, lastStart ?: now)"),
    ("clear: no start leaves its time", CLEARER, "            if (!file.setLastModified(now)) {", "            if (false) {"),
    ("clear: one failed flush ends the others", CLEARER, "suspend { databases.main().history.flush() }", "databases.main().history.flush().let { null }"),
    ("clear: a mark without parts is whole", MARK, "lines.size < 4", "lines.size < 3"),
    ("clear: a start cannot finish it", CLEARER, "            next.takesPlaceOf(running)\n", ""),
    ("clear: the mark comes before all that needs room", CLEARER, "            generation.raise()\n            next.takesPlaceOf(running)\n", "            next.takesPlaceOf(running)\n            generation.raise()\n"),
    ("clear: the number stays", CLEARER, "            generation.raise()\n            next", "            next"),
    ("clear: the number stays at the start", CLEARER, "if (isRunning && !tried { generation.raise() }) return@alone false.also { report() }", ""),
    ("clear: a start that cannot begin runs on", CLEARER, "return@alone false.also { report() }", "return@alone false"),
    ("clear: a start takes what came later", CLEARER, "end = if (isRunning) null else owed.mark.begun", "end = null"),
    ("clear: a start leaves what a set back clock hid", CLEARER, "end = if (isRunning) null else owed.mark.begun", "end = owed.mark.begun"),
    ("clear: a full disk leaves a running mark", CLEARER, "        if (!isDone) report()\n", ""),
    ("clear: an earlier one counts before the one that runs", CLEARER, "val file = if (isRunning) running else failed\n", "val file = if (failed.exists()) failed else running\n"),
    ("clear: an earlier one outlives a later one", CLEARER, "            failed.deleteForGood()\n", ""),
    ("clear: a damaged mark means nothing", CLEARER, "ClearMark(end ?: clock(), parts(known.orEmpty()))", "ClearMark(end ?: clock(), emptyList())"),
    ("clear: a damaged mark goes without the names", CLEARER, "isWhole = known != null)", "isWhole = true)"),
    ("clear: a deleted profile comes back", CLEARER, "known == null || it.profile == null || it.profile == Profile.defaultID || it.profile in known", "true"),
    ("clear: without the names no profile is cleared", CLEARER, "known == null || it.profile == null || it.profile == Profile.defaultID || it.profile in known",
        "it.profile == null || it.profile == Profile.defaultID || it.profile in known.orEmpty()"),
    ("clear: icons still come, and it is done", CLEARER, "if (kind.isDatabase) iconsStopped else", "if (kind.isDatabase) true else"),
    ("clear: icons still come, and nothing is done", CLEARER, "if (kind.isDatabase) iconsStopped else", "if (!iconsStopped) false else"),
    ("clear: the main one is done before the disk has it", CLEARER, ", main::makeDurable))", "))"),
    ("clear: another one is done before the disk has it", CLEARER, "            database.makeDurable()\n", ""),
    ("clear: a profile deleted meanwhile is owed", CLEARER, "if (databases.database(profile) != null) throw error", "throw error"),
    ("clear: the time is cut", MARK, "(begun + HALF)", "begun"),
    ("clear: a damaged date stays", TABLES, " AND $column GLOB '$DATE'", ""),
    ("clear: a date of another type stays", TABLES, "typeof($column) = 'text' AND ", ""),
    ("clear: a pick counts what went", RECORDER, "            db.execute(\"UPDATE inputHistory SET useCount = 1\")\n", ""),
    ("clear: a visit without its page has none", RECORDER, "SELECT url FROM historyPlace UNION SELECT url FROM historyVisit", "SELECT url FROM historyPlace"),
    ("clear: two raises at once", GENERATION, "turn.withLock { work() }", "work()"),
    ("clear: a damaged number goes back", GENERATION, "maxOf(highest + 1, read().also(::finds)?.plus(1) ?: clock().toEpochMilliseconds())", "read().also(::finds)?.plus(1) ?: clock().toEpochMilliseconds()"),
    ("clear: Personal's websites stay", CLEARER, "(listOf(Profile.defaultID) + others)", "others"),
    ("clear: a done part stays in the mark", CLEARER, "file.holds(mark.copy(parts = left))", "file.holds(mark)"),
    ("clear: a mark written anew is of today", CLEARER, "        val _ = Files.setLastModifiedTime(next.toPath(), FileTime.fromMillis(mark.begun.toEpochMilliseconds()))\n", ""),
    ("clear: a mark without its date replaces one", CLEARER, "val _ = Files.setLastModifiedTime(next.toPath(), FileTime.fromMillis(mark.begun.toEpochMilliseconds()))", "val _ = runCatching { Files.setLastModifiedTime(next.toPath(), FileTime.fromMillis(mark.begun.toEpochMilliseconds())) }"),
    ("clear: a start forgets the last one too early", CLEARER, "if (isRunning || owed == null || owed.mark != null) startsNow()", "startsNow()"),
    ("clear: a start with a new mark has no time yet", CLEARER, "tried { failed.holds(mark) }) startsNow()", "tried { failed.holds(mark) }) Unit"),
    ("clear: a start that finished a damaged mark has no time", CLEARER, "            if (readMark(failed).let { it == null || it.mark != null }) startsNow()\n", ""),
    ("clear: a clock that was ahead counts", CLEARER, "minOf(date, now, lastStart ?: now)", "minOf(date, lastStart ?: now)"),
    ("clear: a failed part is done", CLEARER, "val isDone = tried { clear(part, end) }", "val isDone = tried { clear(part, end) }.let { true }"),
    ("clear: a failed website is done", CLEARER, "failed = elsewhere.clearWebsiteData(failed, end)", "elsewhere.clearWebsiteData(failed, end).also { failed = emptySet() }"),
    ("clear: an owed website takes what came later", CLEARER, "clearWebsiteData(failed, end)", "clearWebsiteData(failed, null)"),
    ("clear: Personal counts as another profile", TABLES, " } } - Profile.defaultID", " } }"),
    ("clear: a failure is told as done", CLEARER, "left.isEmpty() && isWhole && tried", "isWhole && tried"),
    ("clear: the choices in memory stay", CLEARER, "listOf(siteChoices::clear, ", "listOf("),
    ("clear: two at once", CLEARER, "turn.withLock { work() }", "work()"),
    ("clear: a cut mark is whole", MARK, " || lines.last() != END", ""),
    ("clear: an unknown part is passed over", MARK, "ClearPart.of(it) ?: return null }", "ClearPart.of(it) }.filterNotNull()"),
    ("clear: a damaged number starts again", GENERATION, "read().also(::finds)?.plus(1) ?: clock().toEpochMilliseconds()", "(read().also(::finds) ?: 0) + 1"),
    ("clear: words of old pages stay", RECORDER, """            else for (index in listOf("historyRanked", "historyLead")) db.execute("INSERT INTO $index($index) VALUES('rebuild')")\n""", ""),
    ("clear: a page ranks by what went", RECORDER, "            for (page in left) HistoryPlace.rebuild(db, page)\n", ""),
    ("clear: icons stay", TABLES, "    Favicon.clear(db, end)\n", ""),
    ("clear: downloads stay", TABLES, "    clearDownloads(db, end)\n", ""),
    ("clear: permissions stay", TABLES, "    clearSitePermissions(db)\n", ""),
    ("clear: a friend's link stays", KEYS, '"PlainPendingFriend", isCleared = true', '"PlainPendingFriend"'),
]
HISTORY = ["HistoryTests", "HistoryRecorderTests", "HistorySearchTests"]
CLEAR = ["BrowsingDataClearerTests"]
CHOICE = ["SiteChoicesTests"]
NOTED = ["SuggestionNotesTests"]
STORAGE_TESTS = {file: HISTORY for file in (RECORDS, SEARCH, PICKS, REPORT)} | {
    RECORDER: [*HISTORY, "MaintenanceTests", *CLEAR], READS: [*HISTORY, "FavoritesTests"], FAVORITES: ["FavoritesTests"], READING: ["ReadingListTests"],
    SETTINGS: ["SettingsTests", *CHOICE], STORE: ["SettingsTests"], KINDS: CHOICE, CHOICES: [*CHOICE, *CLEAR], PERMISSIONS: CHOICE, DOWNLOADS: ["DownloadsTests"],
    ICONS: ["FaviconsTests"], UPKEEP: ["MaintenanceTests"], CLEARER: CLEAR, MARK: CLEAR, GENERATION: CLEAR, TABLES: [*CLEAR, *NOTED], KEYS: CLEAR,
    NOTES: NOTED,
}

FAVORITE, QUERY, ZOOM, HIDDEN, PRIVACY = "FavoriteQuery.kt", "HistoryQuery.kt", "PageZoom.kt", "HiddenItemsChoices.kt", "PrivacyReport.kt"
BROWSER = [
    ("query: LIKE's own signs count", QUERY, 'escaped(it) + "%"', 'it + "%"'),
    ("favorite query: one word is enough", FAVORITE, "words.all(text::hasPiece)", "words.any(text::hasPiece)"),
    ("favorite query: one letter finds titles", FAVORITE, "if (addressOnly) return", "if (false) return"),
    ("hidden: a new order is the same", HIDDEN, " && order == other.order", ""),
    ("query: a word must be whole", QUERY, 'map { quoted(it) + "*" }', "map { quoted(it) }"),
    ("query: a lead that goes on is a beginning", QUERY, 'if (lead.isWhole) "*" else ""', '"*"'),
    ("query: text with a space begins an address", QUERY, "?.takeUnless { it.any(::isSwiftWhitespace) }", ""),
    ("query: a quote ends the phrase", QUERY, '''text.replace("\\"", "\\"\\"")''', "text"),
    ("zoom: a step is its own next", ZOOM, "it > zoom + TOLERANCE", "it >= zoom"),
    ("zoom: a step is its own last", ZOOM, "it < zoom - TOLERANCE", "it <= zoom"),
    ("zoom: a stored value goes down", ZOOM, "minBy { abs(it - zoom) }", "last { it <= zoom }"),
    ("hidden: the oldest site stays", HIDDEN, "        changed.remove(site)\n", ""),
    ("hidden: a site has no limit", HIDDEN, "items.takeLast(FixedChoices.hiddenItemsPerSite) + marks", "items + marks"),
    ("hidden: the first items stay", HIDDEN, "items.takeLast(", "items.take("),
    ("hidden: all have no limit", HIDDEN, "while (size > FixedChoices.hiddenItemsTotalLimit)", "while (false)"),
    ("hidden: the mark is an item", HIDDEN, "count { it != UNLOCK_SCROLL }", "size"),
    ("hidden: the mark alone keeps a site", HIDDEN, "if (items.isEmpty()) return", "if (kept.isEmpty()) return"),
    ("report: a host takes the place of the ones before", PRIVACY, "all[one.tracker].orEmpty() + one.host", "setOf(one.host)"),
    ("report: a tracker is new again", PRIVACY, ".distinct().filter { it !in hosts }", ".distinct()"),
    ("report: a tracker is new for each load", PRIVACY, ".distinct().filter", ".filter"),
    ("report: the hosts are in no order", PRIVACY, "tracker to hosts.sorted()", "tracker to hosts.toList()"),
    ("report: www. is a site", PRIVACY, '.removePrefix("www.")', ""),
    ("report: a day less", PRIVACY, "(FixedChoices.privacyReportDays - 1)", "FixedChoices.privacyReportDays"),
]
BROWSER_TESTS = {FAVORITE: ["FavoriteQueryTests"], QUERY: ["HistoryQueryTests"], ZOOM: ["PageZoomTests"], HIDDEN: ["HiddenItemsChoicesTests"], PRIVACY: ["PrivacyReportTests"]}

SETS = [(STORAGE, STORAGE_TESTS, "core/storage"), (BROWSER, BROWSER_TESTS, "core/browser-core")]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("lists-mutants", rules, tests, module=module) for rules, tests, module in chosen], default=1))
