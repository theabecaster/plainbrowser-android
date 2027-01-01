#!/usr/bin/env python3
"""Breaks the readers and the writes of an import one by one, in a copy, and checks that the tests of their modules notice each.

scripts/import-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (zip, tags, title, json, history, lz4, places, backup, files, work, kept, write; rules; stranger; store), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

ZIP, TAGS, JSON, HISTORY, LZ4 = "ZipFile.kt", "NetscapeBookmarks.kt", "JsonFile.kt", "HistoryFiles.kt", "Lz4.kt"
TITLE, WORK = "Title.kt", "Work.kt"
FIREFOX, READER, KEPT, WRITE, CONTENTS = "FirefoxFiles.kt", "ImportReader.kt", "Kept.kt", "BrowserImporter.kt", "ImportContents.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("zip: a size over the limit is unpacked", ZIP, "if (entry.size > limit) throw ImportException(ImportFailure.TooLarge)", ""),
    ("zip: more comes out than it says", ZIP, "if (written > entry.size) refuse()", ""),
    ("zip: the sum is not checked", ZIP, " || sum.value != entry.crc", ""),
    ("zip: an encrypted file is read", ZIP, "if (entry.isEncrypted) refuse()", ""),
    ("zip: any number of names", ZIP, "if (count > MOST_ENTRIES) refuse()", ""),
    ("zip: a name behind the end", ZIP, "if (at > bytes.size) refuse()", ""),
    ("zip: every file is read", ZIP, "found.size < limit", "true"),
    ("tags: a quoted sign ends a tag", TAGS, "if (close < at) close = nextBehind.from(at)", ""),
    ("tags: a tag may reach through all others", TAGS, "close >= 0 && values <= MOST_VALUES", "close >= 0"),
    ("tags: the next sign is looked for each time", TAGS, "if (at > found || found < bytes.size && bytes[found] != sign.code) {", "if (at > found || found == bytes.size || bytes[found] != sign.code) {"),
    ("tags: a value that never closes ends behind the text", TAGS, "if (at < signs.size) at++", "at++"),
    ("tags: a title of any size", TAGS, "if (end - start <= Title.LONGEST) return", "if (true) return"),
    ("tags: an address of any size", TAGS, "end - start <= longest ->", "true ->"),
    ("tags: names cost nothing", TAGS, "if (readingList.add(it)) kept.add(it)", "readingList.add(it)"),
    ("tags: names cost for ever", TAGS, "        kept.back(before)\n", ""),
    ("tags: lists that stay open cost for ever", TAGS, "        repeat(folders.size) { kept.forget() }\n", ""),
    ("title: a word behind the cut is lost", TITLE, "if (into.isEmpty() || into.last() != ' ') into.append(' ')", "into.append(' ')"),
    ("title: half a letter", TITLE, "if (out.isNotEmpty() && out.last().isHighSurrogate()) out.setLength(out.length - 1)", ""),
    ("tags: folders cost nothing", TAGS, "                    kept.add()\n                    val parent", "                    val parent"),
    ("tags: a folder in the toolbar is not in it", TAGS, "parent.toolbar || own.toolbar", "own.toolbar"),
    ("json: any depth", JSON, "if (depth == DEEPEST) refuse()", "if (depth == 1_000) refuse()"),
    ("json: half a pair", JSON, "if (unit in 0xD800..0xDFFF) {", "if (false) {"),
    ("json: something behind the end", JSON, "if (space(at) != bytes.size) refuse()", ""),
    ("json: no comma between two values", JSON, "if (bytes.orEnd(at) != ','.code) refuse()", ""),
    ("json: a number with a zero before it", JSON, "if (bytes.orEnd(at) == '0'.code) at++ else digits()", "digits()"),
    ("json: bytes that are no letter", JSON, "if (!fits) refuse()", ""),
    ("json: a letter in more bytes than it needs", JSON, "0xE0 -> second in 0xA0..0xBF", "0xE0 -> second in 0x80..0xBF"),
    ("json: a control sign in a text", JSON, "byte < 0x20 -> refuse()", "byte < 0 -> refuse()"),
    ("json: a number beyond the largest", JSON, "double(from, at).isInfinite()) refuse()", "double(from, at).isNaN()) refuse()"),
    ("json: a title cut in an escape", JSON, "at + 1, end, ::behindEscapes)", "at + 1, end)"),
    ("json: a long number", JSON, "if (to - from <= MOST_DIGITS) return", "if (true) return"),
    ("json: a digit far behind", JSON, "rest = rest || byte != '0'.code", "rest = false"),
    ("json: names in escapes", JSON, "const val LONGEST_NAME = 256", "const val LONGEST_NAME = 64"),
    ("json: any size in UTF-8", READER, "JsonFile.rewrite(file, charset, copy, minOf(budget, limits.entry), work)", "JsonFile.rewrite(file, charset, copy, Long.MAX_VALUE, work)"),
    ("json: a cut in UTF-16", JSON, "CodingErrorAction.REPORT).onUnmappable", "CodingErrorAction.REPLACE).onUnmappable"),
    ("history: any age", HISTORY, "if (date < oldest || address == NONE) return", "if (address == NONE) return"),
    ("history: a page that led on", HISTORY, "!entry.leadsOn && ", ""),
    ("history: a page that never opened", HISTORY, "!(entry.failed && entry.visits <= 1)", "true"),
    ("history: the older visit wins", HISTORY, "if (known != null && known.date >= page.date) return", "if (known != null && known.date < page.date) return"),
    ("history: the last of two members", HISTORY, '"title" -> if (title == NONE) title = value', '"title" -> title = value'),
    ("history: what is dropped still counts", HISTORY, "        val newest = pages.values.sortedByDescending { it.date }.take(mostPages)\n        kept.back(before)\n", "        val newest = pages.values.sortedByDescending { it.date }.take(mostPages)\n"),
    ("history: visits that are dropped still count", HISTORY, "        kept.back(before)\n        first.clear()\n", "        first.clear()\n"),
    ("history: more pages than history holds", HISTORY, "pages.values.sortedByDescending { it.date }.take(mostPages)", "pages.values.sortedByDescending { it.date }"),
    ("lz4: any size", LZ4, "if (size > limit) throw ImportException(ImportFailure.TooLarge)", ""),
    ("lz4: a step back before the start", LZ4, "if (back == 0 || back > written) refuse()", "if (back == 0) refuse()"),
    ("lz4: a step back of nothing", LZ4, "if (back == 0 || back > written) refuse()", "if (back > written) refuse()"),
    ("lz4: more than it says", LZ4, "if (count > size - written) refuse()", ""),
    ("lz4: a cancel is not heard", LZ4, "                bytes.work.add(WINDOW)\n", ""),
    ("lz4: less than it says", LZ4, "if (written != size) refuse()", ""),
    ("lz4: a copy reads what was there before it", LZ4, "for (index in 0 until copies) put(window[((written - back) and MASK).toInt()].toInt())",
     "ByteArray(copies.toInt()) { window[((written - back + it) and MASK).toInt()] }.forEach { put(it.toInt()) }"),
    ("places: a table of any shape is read", FIREFOX, "if (!tables.all { db.isPlainTable(it, key = \"id\") }) return@readStrangersFile null", ""),
    ("places: a hidden page is no bookmark", FIREFOX, 'pages(db, "")', 'pages(db, "AND hidden = 0")'),
    ("places: a folder is opened again", FIREFOX, "if (opened.add(next.id)) open", "open"),
    ("places: hidden pages", FIREFOX, 'pages(db, "AND hidden = 0")', 'pages(db, "")'),
    ("places: visits of any age", FIREFOX, "date != null && date >= oldest", "date != null"),
    ("places: the order in the file", FIREFOX, ".sortedByDescending { it.position }", ".asReversed()"),
    ("places: the menu before the toolbar", FIREFOX, 'listOf("toolbar_____", "menu________",', 'listOf("menu________", "toolbar_____",'),
    ("backup: the menu before the toolbar", FIREFOX, 'listOf("toolbarFolder", "bookmarksMenuFolder",', 'listOf("bookmarksMenuFolder", "toolbarFolder",'),
    ("backup: a title loses its tags", FIREFOX, "json.title(it, hasTags = false)", "json.title(it)"),
    ("backup: every folder with a name is kept", FIREFOX, "if (name != null && name in rootNames)", "if (name != null)"),
    ("files: any size", READER, "if (budget < 0) throw ImportException(ImportFailure.TooLarge)", ""),
    ("files: any size out of a zip", READER, "                budget -= entry.size\n", ""),
    ("files: passwords are opened", READER, "if (isSecret(file.name.orEmpty())) continue", ""),
    ("files: passwords in a zip are opened", READER, " && !isSecret(name)", ""),
    ("files: a zip without a bottom", READER, "(depth < DEEPEST_ZIP).also", "(depth < 1_000).also"),
    ("files: the names of sources cost nothing", READER, "        kept.add(name)\n", ""),
    ("files: the start clears what is read now", READER, "listFiles { file -> !file.name.startsWith(process) }", "listFiles()"),
    ("work: no limit", WORK, "if (done > most) throw ImportException(ImportFailure.TooLarge)", ""),
    ("files: the copies stay", READER, "                folder.deleteRecursively()\n", ""),
    ("files: another app's failure is thrown on", READER, "    } catch (_: SecurityException) {\n        refuse()\n    }", "    }"),
    ("files: a cancel is not heard", READER, "checkpoint = { context.ensureActive(); onWork(it) }", "checkpoint = { onWork(it) }"),
    ("files: each history keeps its name", READER, "ImportReader.nameHistorySources(sources))", "sources)"),
    ("kept: no limit", KEPT, "        bytes += cost(texts)\n        if (bytes > limit) throw ImportException(ImportFailure.TooLarge)", "        bytes += cost(texts)"),
    ("kept: a row costs half", KEPT, "const val ROW = 128", "const val ROW = 48"),
    ("write: history deleted before it began", WRITE, "ImportWrite.Stop.HISTORY_CLEARED)", "ImportWrite.Stop.CANCELLED)"),
    ("write: a stop is not said", WRITE, "stopped = stop != null", "stopped = false"),
    ("write: the picked history is not looked at", CONTENTS, "historySources.find { it.id == source }?.pages.orEmpty()", "historySources.firstOrNull()?.pages.orEmpty()"),
    ("write: capitals keep a profile apart", CONTENTS, "Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase()", "name"),
]
CONTRACT, HOSTILE, PLACES, FILES = "ImportContractTests", "HostileFileTests", "HostilePlacesTests", "FirefoxFileTests"
EVERY = [CONTRACT, HOSTILE, PLACES, FILES, "JsonFuzzTests", "BrowserImporterTests", "KeptTests", "HeldTests", "ReaderFuzzTests"]
TESTS = {name: EVERY for name in (ZIP, TAGS, JSON, HISTORY, LZ4, FIREFOX, READER, KEPT, WRITE, CONTENTS, TITLE, WORK)}

RULES, TEXT = "ImportRules.kt", "SwiftText.kt"
BROWSER = [
    ("rules: a start in another spelling is cut by its length", TEXT, "beginsWith(start) -> characters().drop(start.characterCount()).joinToString(\"\")", "beginsWith(start) -> substring(start.length)"),
    ("rules: an address of any length", RULES, "if (trimmed.length > FixedChoices.importMaxURLLength) return null", "if (trimmed.length < 0) return null"),
    ("rules: the length in letters", RULES, "trimmed.any { it >= '\\u0080' } && ", "false && "),
    ("rules: any scheme", RULES, "address.isWeb && ", ""),
    ("rules: no host", RULES, " && !address.encodedHost.isNullOrEmpty()", ""),
    ("rules: a date before browsers", RULES, "if (seconds <= 631_152_000) return null", ""),
    ("rules: a date to come", RULES, "if (date < now + 1.days) date else null", "date"),
    ("rules: a title keeps its tags", RULES, 'if (raw.hasPiece("<")) withoutTags(raw) else raw', "raw"),
    ("rules: a title of any length", RULES, "?.firstCharacters(FixedChoices.importMaxTitleLength)", ""),
    ("rules: half a pair as an entity", RULES, " && it !in 0xD800..0xDFFF", ""),
]
CONNECTION, STRANGER = "Connection.kt", "StrangersFile.kt"
SQLITE = [
    ("stranger: its schema is trusted", CONNECTION, "if (role == ConnectionRole.STRANGER) distrust()", ""),
    ("stranger: SQLite looks for its log", CONNECTION, "else \"immutable=1\"", "else \"immutable=0\""),
    ("stranger: its name is no path", CONNECTION, "File(path).absoluteFile.toURI().rawPath.let", "path.let"),
    ("stranger: SQLite makes an index", CONNECTION, 'executeUncached("PRAGMA automatic_index = OFF")', ""),
    ("stranger: a schema of any size", CONNECTION, "TURNS_FOR_A_SCHEMA)", "1_000_000)"),
    ("stranger: a statement of any size", CONNECTION, "LONGEST_SCHEMA_OF_A_STRANGER, ", "1_000_000, "),
    ("stranger: any time", STRANGER, "db.allow(time)", "db.allow(time * 1000)"),
    ("stranger: columns that are worked out", STRANGER, "hidden <> 0 OR lower(name)", "lower(name)"),
    ("stranger: a column takes the name of the row's number", STRANGER, " OR lower(name) IN ('rowid', '_rowid_', 'oid')", ""),
    ("stranger: a table without the numbers of its rows", STRANGER, " AND wr = 0", ""),
    ("stranger: another key", STRANGER, "if ((row.long(1) != 0L) != (row.long(0) != 0L)) 2 else ", ""),
    ("stranger: a view or a virtual table is a table", STRANGER, " AND type = 'table'", ""),
]
IMPORT, RECORDER = "Import.kt", "HistoryRecorder.kt"
STORAGE = [
    ("store: a favorite twice", IMPORT, "if (!known.add(ImportRules.favoriteKey(favorite.url))) continue", ""),
    ("store: favorites without a limit", IMPORT, "if (added < limit)", "if (true)"),
    ("store: a page of the reading list is written over", IMPORT, "                    if (isNew) {", "                    if (true) {"),
    ("store: the same export again", IMPORT, "if (page.date - known.visitedAt <= sameMoment) continue", ""),
    ("store: the same visit again", IMPORT, "if (isKnown) continue", ""),
    ("store: the sums stay as they were", IMPORT, "for (url in touched) HistoryPlace.rebuild(db, url)", ""),
    ("store: a stop is not heard", IMPORT, "        if (isStopped()) return ImportWrite(added, ImportWrite.Stop.CANCELLED)\n        try {", "        try {"),
    ("store: history that was deleted comes back", RECORDER, "if (begun != generation) throw HistoryImportStopped()", ""),
    ("store: a batch goes before what was recorded", RECORDER, "write: (Database) -> T): T = queue.after {", "write: (Database) -> T): T = run {"),
]

if __name__ == "__main__":
    wanted = sys.argv[1:]
    parts = [
        (BREAKS, TESTS, "engine/import", "engine/import/src/main/kotlin/com/plainbrowser/engine/browserimport/", ()),
        (BROWSER, {RULES: ["ImportRulesTests"], TEXT: ["AddressBarSuggestionsTests"]}, "core/browser-core", None, ("*ImportRulesTests", "*AddressBarSuggestionsTests")),
        (SQLITE, {name: ["StrangersFileTests"] for name in (CONNECTION, STRANGER)}, "core/sqlite", None, ("*StrangersFileTests",)),
        (STORAGE, {name: ["ImportTests"] for name in (IMPORT, RECORDER)}, "core/storage", None, ("*.ImportTests",)),
    ]
    chosen = [part for part in parts if not wanted or any(w in b[0] for w in wanted for b in part[0])]
    sys.exit(max([mutants.main("import-mutants", rules, tests, module=module, sources=sources, only=only)
                  for rules, tests, module, sources, only in chosen], default=1))
