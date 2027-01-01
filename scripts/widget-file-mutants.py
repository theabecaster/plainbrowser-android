#!/usr/bin/env python3
"""Breaks a rule of the widget's file and of what writes it, one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. Runs on a test Mac."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

FILE, SYNC = "SharedFavorites.kt", "SystemSync.kt"

# The other profile of the tests.
OTHER = 'java.util.UUID.fromString("00000000-0000-4000-8000-00000000000b")'

# Name, file, the line as it is, the line broken.
SHARED = [
    ("a title keeps its spaces", FILE, "title?.swiftTrimmed()?.ifEmpty", "title?.ifEmpty"),
    ("a site keeps its www", FILE, '?.withoutStart("www.")', ""),
    ("the letter is any sign", FILE, "isSwiftLetter(it) || isSwiftNumber(it)", "it > 0"),
    ("a digit is no letter", FILE, " || isSwiftNumber(it)", ""),
    ("the letter stays small", FILE, "?.uppercase()", ""),
    ("a damaged list is an empty one", FILE, 'StoredJson.rows(bytes.decodeToString()) ?: throw IOException("a damaged list")', "StoredJson.rows(bytes.decodeToString()).orEmpty()"),
    ("no file is a failure", FILE, "catch (_: NoSuchFileException) { return null }", "catch (_: java.nio.file.FileAlreadyExistsException) { return null }"),
    ("the list is written in place", FILE, "file.replaceText(", "file.apply { parentFile.mkdirs() }.writeText("),
    ("the icon is not written into the list", FILE, ', "icon" to it.icon', ""),
    ("an icon's name may lead elsewhere", FILE, "'/' !in name && ", ""),
    ("an icon may be hidden", FILE, ' && !name.startsWith(".")', ""),
    ("an icon may be any file", FILE, "name.endsWith(END) && ", ""),
    ("the same picture is written again", FILE, "if (place.facts() == null) place", "place"),
    ("the name is longer than the iPhone's", FILE, "NAME_BYTES = 12", "NAME_BYTES = 13"),
    ("no icon goes", FILE, "if (name !in kept) icons.resolve(name).delete()", "if (name !in kept) icons.resolve(name)"),
    ("every icon goes", FILE, "if (name !in kept) icons", "icons"),
    ("the widget shows five", FILE, "SLOTS = 4", "SLOTS = 5"),
    ("a failed read empties the widget", FILE, "last?.favorites.orEmpty()", "emptyList()"),
    ("a failed read takes the icons", FILE, "last?.icons.orEmpty()", "emptyMap()"),
    ("a failed read is not told", FILE, "readFailed = true)", "readFailed = false)"),
    ("a failed read is not tried again", FILE, "if (readFailed) 15.minutes else null", "null"),
    ("the widget looks again and again", FILE, "if (readFailed) 15.minutes else null", "15.minutes"),
    ("an isolated run writes a person's file", FILE, "(TestIsolation.directory ?: files())", "files()"),
]
WRITER = [
    ("an unchanged list is written", SYNC, "if (now != before) {", "run {"),
    ("a file that cannot be read stays", SYNC, "try { file.read() } catch (_: IOException) { null }", "try { file.read() } catch (_: IOException) { emptyList() }"),
    ("a failed write counts as written", SYNC, "            inFile = null\n            WriteFailures", "            inFile = favorites\n            WriteFailures"),
    ("a failed write is not told", SYNC, "            WriteFailures.note(WriteSites.widgetFavorites, error)\n", ""),
    ("nobody redraws the widget", SYNC, "shown(now) != shown(before)) redraw()", "shown(now) != shown(before)) Unit"),
    ("icons that nobody sees redraw the widget", SYNC, "if (isNewList || before == null || shown(now) != shown(before)) redraw()", "redraw()"),
    ("a change behind the fourth is not redrawn", SYNC, "if (isNewList || before", "if (before"),
    ("old icons stay", SYNC, "                file.removeIcons(named)\n", ""),
    ("an icon that is gone is still known", SYNC, "                written.values.retainAll { it.name in named }\n", ""),
    ("a new icon of a site is missed", SYNC, "written[it]?.icon != stored[it]", "it !in written"),
    ("an icon that is not stored any more is shown", SYNC, "favorite.iconSite?.takeIf { it in stored }?.let", "favorite.iconSite?.let"),
    ("a site is asked again and again", SYNC, "it !in written && asked.add(it)", "it !in written"),
    ("a site with an icon is asked", SYNC, "it !in written && asked.add(it)", "asked.add(it)"),
    ("all at once", SYNC, "slots.withPermit { icons.iconOrNull(page) }", "icons.iconOrNull(page)"),
    ("a slow site keeps all waiting", SYNC, "if (open > 0 && loaded.size < size) return", "if (open > 0) return"),
    ("each icon is written by itself", SYNC, "if (open > 0 && loaded.size < size) return", "if (picture == null && open > 0) return"),
    ("a long list is written for every batch", SYNC, "maxOf(size, favorites.orEmpty().size / 8)", "size"),
    ("the widget waits for a long list", SYNC, " || shown(favorites.orEmpty()).any { it.iconSite in sites }", ""),
    ("the last icons are not written", SYNC, "val isDue = open == 0 || ", "val isDue = "),
    ("a time limit of the loader ends the queue", SYNC, "    } catch (_: Exception) {\n        // Its own", "    } catch (_: IOException) {\n        // Its own"),
    ("a failure of the loader ends the queue", SYNC, "    } catch (_: Exception) {\n        // Its own", "    } catch (_: CancellationException) {\n        // Its own"),
    ("sites are asked during a clear", SYNC, "        if (isClearing) return\n", ""),
    ("after a clear nobody is asked", SYNC, "        isClearing = false\n", ""),
    ("after a clear only new sites are asked", SYNC, "        asked.clear()\n", ""),
    ("a clear lets the loads go on", SYNC, "        round.cancel()\n", ""),
    ("what comes after a clear is stored", SYNC, "                currentCoroutineContext().ensureActive()\n", ""),
    ("a clear forgets that loads still run", SYNC, "        round = newRound()\n        open = 0", "        round = newRound()\n        repeat(FixedChoices.favoriteIconFetchConcurrency - slots.availablePermits) { slots.release() }\n        open = 0"),
    ("the loads of before a clear are waited for", SYNC, "        open = 0\n        loaded.clear()\n        unnamed = 0", "        loaded.clear()\n        unnamed = 0"),
    ("a clear writes an empty list", SYNC, "        if (favorites == null) return@withLock\n", ""),
    ("the favorites of another profile are followed", SYNC, "        database.favoritesChanges()", "        (databases.database(OTHER) ?: database).favoritesChanges()".replace("OTHER", OTHER)),
    ("the icons of another profile are shown", SYNC, "        val stored = database.faviconMetadata(", "        val stored = databases.database(OTHER)!!.faviconMetadata(".replace("OTHER", OTHER)),
]

if __name__ == "__main__":
    wanted = mutants.pick(SHARED + WRITER)
    parts = [(SHARED, FILE, "SharedFavoritesTests", "core/shared", "test"), (WRITER, SYNC, "SystemSyncTests", "engine/system-sync", "testDebugUnitTest")]
    sys.exit(max(mutants.main("widget-file-mutants", breaks, {file: [tests]}, module, task, only=[f"*{tests}"]) for breaks, file, tests, module, task in parts if any(b in wanted for b in breaks)))
