#!/usr/bin/env python3
"""Breaks the rules of the saved packages one by one, in a copy, and checks that the tests of :core:storage notice each.

scripts/packages-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

STORE, MODEL, TABLES = "Packages.kt", "PackagesModel.kt", "Baseline.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    # The store
    ("a name keeps its spaces", STORE, "val given = name.swiftTrimmed()\n    val known", "val given = name\n    val known"),
    ("saving again takes the newer writing", STORE, 'db.execute("UPDATE package SET name = ? WHERE id = ?", arguments(given, known.id))',
     'db.execute("UPDATE package SET name = ?, code = ? WHERE id = ?", arguments(given, code.written, known.id))'),
    ("saving again without a name empties it", STORE, "given.isNotEmpty() && given != known.name", "given != known.name"),
    ("the same name is written again", STORE, "given.isNotEmpty() && given != known.name", "given.isNotEmpty()"),
    ("a package may have no name", STORE, "given.ifEmpty { unnamed }", "given"),
    ("received ones come first", STORE, "ORDER BY receivedAt IS NOT NULL, ", "ORDER BY receivedAt IS NULL, "),
    ("the first received is on top", STORE, "receivedAt DESC, savedAt DESC", "receivedAt, savedAt DESC"),
    ("the first saved is on top", STORE, "receivedAt DESC, savedAt DESC", "receivedAt DESC, savedAt"),
    ("a limit below nothing is none", STORE, "maxOf(limit, 0)", "limit"),
    ("a rename may empty the name", STORE, "name.swiftTrimmed().ifEmpty { return }", "name.swiftTrimmed()"),
    ("one received just then goes", STORE, "WHERE receivedAt < ?", "WHERE receivedAt <= ?"),
    ("one on its way goes", STORE, "WHERE receivedAt < ?", "WHERE coalesce(receivedAt, '') < ?"),
    ("a deleted package is not marked", TABLES, """        trigger("package_ad", "DELETE", "\\"package\\"", mark("package", "old.key")),\n""", ""),
    # The model
    ("the clean-up keeps the list away", MODEL, "attempt { database.pruneReceivedPackages(clock() - FixedChoices.packageReceivedKeep) }",
     "database.pruneReceivedPackages(clock() - FixedChoices.packageReceivedKeep)"),
    ("nothing is cleaned up", MODEL, "            attempt { database.pruneReceivedPackages(clock() - FixedChoices.packageReceivedKeep) }\n", ""),
    ("an older read is shown", MODEL, "            mine != newestRead -> Unit\n", ""),
    ("a later read that failed says so", MODEL, "failed.value = !loaded.value", "failed.value = true"),
    ("a first read that failed is silent", MODEL, "read == null -> failed.value = !loaded.value", "read == null -> Unit"),
    ("a name that waits does not show", MODEL, "read.map { saved -> pendingNames[saved.id]?.let { saved.copy(name = it) } ?: saved }", "read"),
    ("a refused name is not tried again", MODEL, "        writeNames()\n        val read", "        if (unsaved.value.isEmpty()) writeNames()\n        val read"),
    ("two writes of names at once", MODEL, "nameWrites.withLock {", "run {"),
    ("an older name ends a newer one's wait", MODEL, "                if (pendingNames[id] != name) continue\n", ""),
    ("a refused name is not said", MODEL, "if (isWritten) giveUpName(id) else unsaved.value += id", "if (isWritten) giveUpName(id)"),
    ("a written name is still said to be refused", MODEL, "        pendingNames.remove(id)\n        unsaved.value -= id\n", "        pendingNames.remove(id)\n"),
    ("a name that was given up is written later", MODEL, "        pendingNames.remove(id)\n", ""),
    ("the glyph waits for the write", MODEL, "                keys.value += code.key\n", ""),
    ("the glyph of a failed save stays", MODEL, "else keys.value = list.value.mapTo(HashSet()) { it.key }", "else Unit"),
    ("an older name goes over a newer save", MODEL, "if (saved != null) giveUpName(saved.id) else", "if (saved == null)"),
    ("a new name shows late", MODEL, "        list.value = list.value.map { if (it.id == id) it.copy(name = name) else it }\n", ""),
    ("a removed package shows until it is written", MODEL, "        list.value = list.value.filter { it.id != saved.id }\n", ""),
    ("a removed package's glyph stays filled", MODEL, "        keys.value -= saved.key\n", ""),
    ("a removed package's name is still refused", MODEL, "        giveUpName(saved.id)\n        attempt", "        attempt"),
    ("a closed screen cuts the write short", MODEL, "suspend fun reload() = withContext(NonCancellable) {", "suspend fun reload() = withContext(kotlin.coroutines.EmptyCoroutineContext) {"),
]
TESTS = {STORE: ["PackagesTests"], MODEL: ["PackagesModelTests"], TABLES: ["PackagesTests", "SchemaTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("packages-mutants", BREAKS, TESTS, module="core/storage"))
