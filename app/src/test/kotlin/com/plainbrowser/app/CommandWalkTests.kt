package com.plainbrowser.app

import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Many ways that links and windows can go, by chance: windows that are used, covered, destroyed, back again or gone, screens that are replaced, and a store
 * that cannot be read at first. Each link runs once whatever happens, and within a window in order.
 */
class CommandWalkTests {
    @get:Rule val folder = TemporaryFolder()
    private val seeds = 600

    private class Place(val id: WindowID, var screen: Screen)

    @Test fun eachLinkOnceAndInOrder() = runBlocking {
        val seen = HashMap<String, Int>()
        for (seed in 0 until seeds) withTimeout(30.seconds) { walk(seed, seen) }
        for (what in listOf("made anew", "never back", "closed", "going", "ended by Android", "replaced", "read late", "copy", "links behind")) assertTrue("$what: ${seen[what]}, or the walks prove nothing", (seen[what] ?: 0) >= seeds / 30)
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.walk(seed: Int, seen: MutableMap<String, Int>) {
        val random = Random(seed)
        val databases = Databases(RestoreGate.NothingToRestore) { folder.root.resolve("$seed") }
        var isBroken = random.nextBoolean()
        // Half of the walks lose no window: only there the order is the same everywhere.
        val losesWindows = random.nextBoolean()
        val story = ArrayList<String>()
        fun tell(what: String) { story += what; seen.merge(what, 1, Int::plus) }
        val sent = ArrayList<UUID>()
        val copies = HashSet<String>()
        val all = ArrayList<Screen>()
        val got = HashMap<WindowID, ArrayList<Screen>>()
        runProcess({ if (isBroken) throw IOException("seed $seed") else databases.main() }) {
            val here = ArrayList<Place>()
            val lost = ArrayList<Place>()
            var task = 0
            fun next() = Delivery(link("heron${sent.size}")).also { sent += it.id }
            fun screen(at: Int) = Screen(at).also { screen ->
                if (random.nextInt(3) == 0) screen.frame = CompletableDeferred()
                screen.layer = Layer(isOpen = random.nextInt(3) == 0)
                all += screen
            }
            fun arrives(screen: Screen, copy: Delivery? = null, saved: SavedWindow? = null): Place {
                val id = comes(screen, copy, isFront = random.nextBoolean(), isNewWindow = saved == null && here.isNotEmpty(), saved = saved)
                got.getOrPut(id) { ArrayList() } += screen
                return Place(id, screen).also { here += it }
            }
            repeat(random.nextInt(10, 40)) {
                val place = here.randomOrNull(random)
                when (random.nextInt(17)) {
                    0, 1, 2 -> (random.nextInt(4) > 0).let { mayCome ->
                        registry.commands.add(List(random.nextInt(1, 12)) { next() }, mayCome)
                        tell(if (mayCome) "links" else "links behind")
                    }
                    3 -> if (here.size < 3) arrives(screen(++task)).also { tell("window") }
                    4 -> if (here.size < 3) next().let { sentAlone ->
                        copies += (sentAlone.command as PlainCommand.Open).url
                        arrives(screen(++task), copy = sentAlone.asCopy())
                        tell("copy")
                    }
                    5 -> place?.let { registry.used(it.id) }
                    6 -> place?.screen?.frame?.complete(Unit)
                    7 -> place?.screen?.layer?.goes()
                    8 -> place?.screen?.replace(isOpen = random.nextBoolean())?.also { tell("replaced") }
                    9, 15, 16 -> if (losesWindows && place != null) {
                        here -= place
                        val isClosed = random.nextInt(4) == 0 || place.screen.isGoing
                        val isChanging = !isClosed && random.nextBoolean()
                        if (isClosed) tasks -= place.screen.getTaskId()
                        if (isChanging) lost += place
                        registry.destroyed(place.screen, place.id, isFinishing = isClosed, byApp = isClosed, isChanging = isChanging)
                        tell(if (isClosed) "closed" else if (isChanging) "destroyed for a change" else "ended by Android")
                    }
                    10, 13, 14 -> if (lost.isNotEmpty() && random.nextInt(3) > 0) lost.removeLastOrNull()?.let { place ->
                        if (place.screen.getTaskId() !in tasks) return@let
                        arrives(screen(place.screen.getTaskId()), saved = SavedWindow(place.id, isPrivate = false))
                        tell("made anew")
                    } else if (waits.isNotEmpty()) {
                        passWaits()
                        tell("never back")
                    }
                    11 -> if (losesWindows && place != null) {
                        place.screen.isGoing = true
                        tell("going")
                    }
                    12 -> {
                        if (isBroken) tell("read late")
                        isBroken = false
                        registry.load()
                    }
                }
                if (random.nextInt(4) == 0) time += random.nextInt(12).seconds
                if (random.nextBoolean()) yield()
            }
            // Now nothing is in the way any more, and one window comes.
            isBroken = false
            for (place in here.filter { it.screen.isGoing }) {
                here -= place
                tasks -= place.screen.getTaskId()
                registry.destroyed(place.screen, place.id, isFinishing = true, byApp = true)
            }
            arrives(screen(++task))
            for (screen in all) {
                screen.frame?.complete(Unit)
                screen.layer.goes()
            }
            passWaits()
            settled()
            val ran = all.flatMap { it.got }.map { (it as PlainCommand.Open).url }
            val wrong = "seed $seed, ${story.joinToString()}"
            assertEquals("$wrong: each once", sent.indices.map { "https://heron$it.example/" }.sorted(), ran.sorted())
            if (!losesWindows) for (screens in got.values) {
                val numbers = screens.flatMap { it.got }.map { (it as PlainCommand.Open).url }.filter { it !in copies }.map { it.filter(Char::isDigit).toInt() }
                assertEquals("$wrong: in order", numbers.sorted(), numbers)
            }
        }
    }
}
