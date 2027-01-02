package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.doorAddressLimit
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.browsercore.windowGoneLook
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.RestoreGate
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val chat = PlainCommand.OpenChat("c1", accountTag = "tag-a")

/** Commands from outside on their way to a window (docs/plan/01, 2.3): in order, once, and over a real store. */
class CommandTests {
    @get:Rule val folder = TemporaryFolder()
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30.seconds) { body() } }

    private fun AppProcess.addresses(window: WindowID, isPrivate: Boolean = false) =
        registry.store.window(window)!!.let { if (isPrivate) it.privateTabIDs else it.tabIDs }.map { registry.store.tabs.getValue(it).url }

    private suspend fun CoroutineScope.process(database: suspend () -> AppDatabase = databases::main, body: suspend AppProcess.() -> Unit) = runProcess(database, body)

    // Which window

    @Test fun aLivingWindowGetsItAndComesForward() = test {
        process {
            val window = comes(Screen(1))
            val sent = Delivery(link("heron"))
            registry.commands.add(sent)
            assertEquals(listOf(1), phone.forward)
            assertEquals(0, phone.opened.size)
            assertEquals("the tab's id is the delivery's", sent.id, registry.store.selectedTabID(window))
        }
    }

    @Test fun theWindowLastInFrontGetsIt() = test {
        process {
            val first = comes(Screen(1))
            val second = registry.created(Screen(2).also { tasks = listOf(2, 1) }, null, isNewWindow = true).id
            registry.arrived(registry.live(second)!!, second, null)
            registry.used(second)
            registry.used(first)
            registry.commands.add(Delivery(link("heron")))
            assertEquals(listOf("https://heron.example/"), addresses(first))
            assertEquals(emptyList<String>(), addresses(second))
        }
    }

    /** Side by side both have started. The last to do so is not the one that the person touched last. */
    @Test fun theHalfInUseGetsIt() = test {
        for (usesPrivate in listOf(true, false)) process {
            val private = comes(Screen(1, isPrivate = true))
            val ordinary = comes(Screen(2), isNewWindow = true)
            registry.used(if (usesPrivate) private else ordinary)
            repeat(2) { registry.cameToFront() }
            registry.commands.add(Delivery(link("heron")))
            val heron = listOf("https://heron.example/")
            assertEquals(if (usesPrivate) heron else emptyList(), addresses(private, isPrivate = true))
            assertEquals(if (usesPrivate) emptyList() else heron, addresses(ordinary))
        }
    }

    /** Android makes the Activity of the other half anew: that does not make it the one in use. */
    @Test fun aWindowMadeBesideTheOneInUse() = test {
        process {
            val inUse = comes(Screen(1))
            comes(Screen(2), isFront = false, isNewWindow = true)
            registry.commands.add(Delivery(link("heron")))
            assertEquals(listOf("https://heron.example/"), addresses(inUse))
        }
    }

    /** Meant so (docs/decisions.md): the order holds within a window. One that waits for its sheet does not hold up the other. */
    @Test fun aWindowThatWaitsHoldsUpNoOther() = test {
        process {
            val slow = Screen(1).apply { leaving = CompletableDeferred() }
            val first = comes(slow)
            registry.commands.add(Delivery(link("heron")))
            val second = comes(Screen(2), isNewWindow = true)
            registry.commands.add(Delivery(link("egret")))
            assertEquals(listOf("https://egret.example/"), addresses(second))
            assertEquals(emptyList<String>(), addresses(first))
            slow.leaving!!.complete(Unit)
            assertEquals(listOf("https://heron.example/"), addresses(first))
        }
    }

    // The first frame

    /** They have their window at once and run once it is drawn. */
    @Test fun nothingRunsBeforeTheFirstFrame() = test {
        for (copies in listOf(emptyList(), listOf("copy"))) process {
            val screen = Screen(1).apply { frame = CompletableDeferred() }
            repeat(3) { registry.commands.add(Delivery(link("heron$it"))) }
            val window = comes(screen, copy = copies.firstOrNull()?.let { Delivery(link(it)).asCopy() })
            registry.commands.add(Delivery(link("egret")))
            assertEquals(emptyList<PlainCommand>(), screen.got)
            assertEquals("nor is the store read for them", 0, openings)
            screen.frame!!.complete(Unit)
            settled()
            assertEquals((copies + listOf("heron0", "heron1", "heron2", "egret")).map { "https://$it.example/" }, addresses(window))
        }
    }

    /** Between two turns the main thread belongs to others. Only the last of what waits is shown, so no page is loaded for the rest. */
    @Test fun aFloodComesInTurns() = test {
        process {
            val shown = ArrayList<String?>()
            val window = comes(Screen(1))
            registry.store.observe { store, _ -> shown += store.selectedTabID(window)?.let { store.tabs.getValue(it).url } }
            val all = List(20) { Delivery(link("heron$it")) }
            registry.commands.add(all)
            assertEquals(8, addresses(window).size)
            yield()
            assertEquals(16, addresses(window).size)
            settled()
            assertEquals(all.map { it.id }, registry.store.window(window)!!.tabIDs)
            assertEquals(all.last().id, registry.store.selectedTabID(window))
            assertEquals(setOf(null, "https://heron19.example/"), shown.toSet())
        }
    }

    @Test fun aWindowWhoseTaskHasGoneIsPassedOver() = test {
        process {
            val window = comes(Screen(1))
            tasks = emptyList()
            registry.commands.add(Delivery(link("heron")))
            assertEquals(1, phone.opened.size)
            assertEquals(emptyList<String>(), addresses(window))
            assertEquals(listOf("https://heron.example/"), addresses(comes(Screen(2))).takeLast(1))
        }
    }

    @Test fun aTaskWithoutAnActivityIsWoken() = test {
        process {
            tasks = listOf(7)
            registry.commands.add(Delivery(link("heron")))
            assertEquals(listOf(7), phone.forward)
            assertEquals(0, phone.opened.size)
            assertEquals(listOf("https://heron.example/"), addresses(comes(Screen(7))))
        }
    }

    // Order, and once

    @Test fun twoTapsOnOneLinkAreTwoTabs() = test {
        process {
            val window = comes(Screen(1))
            repeat(2) { registry.commands.add(Delivery(link("heron"))) }
            assertEquals(2, addresses(window).size)
        }
    }

    @Test fun oneDeliveryIsTakenOnce() = test {
        process {
            val sent = Delivery(link("heron"))
            registry.commands.add(sent)
            registry.commands.add(sent)
            val window = comes(Screen(1), copy = sent.asCopy())
            assertEquals(1, addresses(window).size)
            registry.arrived(registry.live(window)!!, window, sent.asCopy())
            assertEquals(1, addresses(window).size)
            val other = Delivery(PlainCommand.ShowTabs)
            repeat(2) { registry.commands.add(other) }
            assertEquals(1, (registry.live(window) as Screen).got.count { it == PlainCommand.ShowTabs })
        }
    }

    /** The store may be held back, and may fail: the links are there, in order, with one launch. */
    @Test fun threeDuringAColdStart() = test {
        val late = CompletableDeferred<Unit>()
        for (database in listOf<suspend () -> AppDatabase>({ late.await(); databases.main() }, { throw IOException() })) process(database) {
            val names = listOf("heron", "egret", "bittern")
            for (name in names) registry.commands.add(Delivery(link(name)))
            assertEquals(1, phone.opened.size)
            val window = comes(Screen(1))
            assertEquals(names.map { "https://$it.example/" }, addresses(window))
            late.complete(Unit)
            registry.load()
            assertEquals(names.map { "https://$it.example/" }, addresses(window))
        }
    }

    @Test fun oneThatComesBeforeThePickUpIsLast() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            val screen = Screen(1)
            tasks = listOf(1)
            val window = registry.created(screen, null).id
            registry.commands.add(Delivery(link("egret")))
            registry.arrived(screen, window, null)
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
        }
    }

    /** What leaves for the first holds the second back too. */
    @Test fun eachWaitsForAClearScreen() = test {
        process {
            val screen = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(screen)
            registry.commands.add(Delivery(link("heron")))
            registry.commands.add(Delivery(PlainCommand.ShowTabs))
            assertEquals(emptyList<String>(), addresses(window))
            screen.leaving!!.complete(Unit)
            assertEquals(listOf("https://heron.example/"), addresses(window))
            assertEquals(listOf(link("heron"), PlainCommand.ShowTabs), screen.got)
        }
    }

    /** As the iPhone, which has no limit: a tab for each, and no second window. */
    @Test fun aFloodIsManyTabsInOneWindow() = test {
        process {
            repeat(50) { registry.commands.add(Delivery(link("heron$it"))) }
            assertEquals(1, phone.opened.size)
            val window = comes(Screen(1))
            repeat(50) { registry.commands.add(Delivery(link("egret$it"))) }
            settled()
            assertEquals(1, phone.opened.size)
            assertEquals(List(50) { "https://heron$it.example/" } + List(50) { "https://egret$it.example/" }, addresses(window))
        }
    }

    @Test fun aBurstAsksForTheWindowOnce() = test {
        process {
            val window = comes(Screen(1))
            registry.commands.add(List(5) { Delivery(link("heron$it")) })
            assertEquals(listOf(1), phone.forward)
            assertEquals(List(5) { "https://heron$it.example/" }, addresses(window))
            registry.commands.add(emptyList())
            assertEquals(1, phone.forward.size)
        }
    }

    // A launch, a window that goes

    @Test fun aLaunchThatFailedIsTriedAgain() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            time += 9.seconds
            registry.commands.add(Delivery(link("egret")))
            assertEquals(1, phone.opened.size)
            time += 1.seconds
            registry.commands.add(Delivery(link("bittern")))
            assertEquals(2, phone.opened.size)
        }
    }

    /** The task is there although its Activity takes long: it is asked for again, and no second one is made. */
    @Test fun anActivityThatComesAfterItWasGivenUp() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            tasks = listOf(3)
            time += 11.seconds
            registry.commands.add(Delivery(link("egret")))
            assertEquals(1, phone.opened.size)
            assertEquals(listOf(3), phone.forward)
            val window = comes(Screen(3))
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
            time += 11.seconds
            registry.commands.add(Delivery(link("bittern")))
            assertEquals(1, phone.opened.size)
            assertEquals(1, registry.store.windows.size)
            assertEquals(3, addresses(window).size)
        }
    }

    /** A second Activity that Android made after all finds nothing left to do. */
    @Test fun bothActivitiesOfTwoLaunchesCome() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            time += 11.seconds
            registry.commands.add(Delivery(link("egret")))
            assertEquals(2, phone.opened.size)
            val first = comes(Screen(1), copy = phone.opened[0].asCopy())
            comes(Screen(2), copy = phone.opened[1].asCopy())
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(first))
            assertEquals(2, registry.store.tabs.size)
        }
    }

    @Test fun aWindowMadeAnewGoesOnWithWhatWaited() = test {
        for (isOldGoneFirst in listOf(true, false)) process {
            val old = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(old)
            for (name in listOf("heron", "egret")) registry.commands.add(Delivery(link(name)))
            fun goes() = registry.destroyed(old, window, isFinishing = false, byApp = false, isChanging = true)
            if (isOldGoneFirst) goes()
            val new = Screen(1)
            registry.created(new, SavedWindow(window, isPrivate = false))
            registry.arrived(new, window, null)
            if (!isOldGoneFirst) goes()
            old.leaving!!.complete(Unit)
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
            assertEquals("no other window is asked for", listOf(1, 1), phone.forward)
            assertEquals(2, new.got.size)
            assertEquals(0, old.got.size)
        }
    }

    @Test fun whatAClosedWindowLeavesGoesToANewOne() = test {
        process {
            val old = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(old)
            for (name in listOf("heron", "egret")) registry.commands.add(Delivery(link(name)))
            tasks = emptyList()
            registry.destroyed(old, window, isFinishing = true, byApp = true)
            assertEquals(1, phone.opened.size)
            val next = Screen(2)
            comes(next)
            assertEquals(listOf(link("heron"), link("egret")), next.got)
        }
    }

    /** Android ended the Activity alone, for its memory: what waited goes to the window that is there, in its order, and none comes forward. */
    @Test fun aWindowThatAndroidEnds() = test {
        for (hasArrived in listOf(true, false)) process {
            val old = Screen(1).apply { leaving = CompletableDeferred() }
            tasks = listOf(1)
            val window = registry.created(old, null).id
            if (hasArrived) registry.arrived(old, window, null)
            val screen = Screen(2)
            comes(screen, isFront = false, isNewWindow = true)
            registry.used(window)
            for (name in listOf("heron", "egret")) registry.commands.add(Delivery(link(name)))
            val forward = phone.forward.toList()
            registry.destroyed(old, window, isFinishing = false, byApp = false)
            assertEquals(listOf(link("heron"), link("egret")), screen.got)
            assertEquals("none comes forward", forward, phone.forward)
            assertEquals(0, phone.opened.size)
        }
    }

    /** So a turned window is not one that the person came to. */
    @Test fun theLastOneUsedStaysItWhileItIsMadeAnew() = test {
        process {
            val old = Screen(1)
            val window = comes(old)
            registry.used(window)
            registry.unused(window)
            registry.destroyed(old, window, isFinishing = false, byApp = false, isChanging = true)
            assertEquals(window, registry.lastUsed)
            val other = comes(Screen(2), isNewWindow = true)
            registry.used(other)
            assertEquals(other, registry.lastUsed)
        }
    }

    /** Android makes it anew: what waits stays its own, whichever window comes meanwhile. One that never comes back holds it for ten seconds. */
    @Test fun aWindowBeingMadeAnew() = test {
        for (comesBack in listOf(true, false)) process {
            val old = Screen(1, isPrivate = true).apply { leaving = CompletableDeferred() }
            val window = comes(old)
            registry.commands.add(Delivery(link("heron")))
            registry.destroyed(old, window, isFinishing = false, byApp = false, isChanging = true)
            val other = comes(Screen(2), isNewWindow = true)
            assertEquals(emptyList<String>(), addresses(other))
            assertEquals(listOf(10.seconds), waits.map { it.first })
            if (comesBack) {
                val new = Screen(1, isPrivate = true).apply { leaving = CompletableDeferred() }
                registry.arrived(new.also { registry.created(it, SavedWindow(window, isPrivate = true)) }, window, null)
                passWaits()
                assertEquals("they are its own while it waits, too", emptyList<String>(), addresses(other))
                new.leaving!!.complete(Unit)
                settled()
                assertEquals(listOf(link("heron")), new.got)
            } else {
                passWaits()
                settled()
                assertEquals(1, addresses(other).size)
            }
        }
    }

    /** The only window: its commands stay for the next one, and nothing comes up by itself. */
    @Test fun noOtherWindowIsThere() = test {
        process {
            val old = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(old)
            registry.commands.add(Delivery(link("heron")))
            registry.destroyed(old, window, isFinishing = false, byApp = false)
            assertEquals(listOf(1) to 0, phone.forward to phone.opened.size)
            assertEquals(listOf("https://heron.example/"), addresses(comes(Screen(2))))
        }
    }

    /** Back closed it, and Android has not destroyed it yet: it gets nothing any more. */
    @Test fun aWindowOnItsWayOut() = test {
        for (hasAnother in listOf(true, false)) for (isWaiting in listOf(true, false)) process {
            val other = Screen(2)
            if (hasAnother) comes(other)
            val going = Screen(1)
            val window = comes(going, isNewWindow = hasAnother)
            if (isWaiting) going.leaving = CompletableDeferred()
            if (isWaiting) registry.commands.add(Delivery(link("heron")))
            going.isGoing = true
            going.leaving?.complete(Unit)
            if (!isWaiting) registry.commands.add(Delivery(link("heron")))
            assertEquals(emptyList<PlainCommand>(), going.got)
            if (hasAnother && !isWaiting) assertEquals("the other one has it at once", listOf(link("heron")), other.got)
            if (!hasAnother) assertEquals("its task would come back empty", 0, phone.opened.size)
            tasks -= 1
            registry.destroyed(going, window, isFinishing = true, byApp = true)
            val next = if (hasAnother) other else Screen(3).also { comes(it) }
            assertEquals(if (hasAnother) 0 else 1, phone.opened.size)
            assertEquals(listOf(link("heron")), next.got)
        }
    }

    /** They came as the person had gone to another app: a window that is there takes them where it is, else the next one. */
    @Test fun nothingComesUpOverAnotherApp() = test {
        for (hasWindow in listOf(true, false)) process {
            val window = if (hasWindow) comes(Screen(1)) else null
            tasks = listOf(1)
            registry.commands.add(listOf(Delivery(link("heron")), Delivery(link("egret"))), mayCome = false)
            assertEquals(emptyList<Int>() to 0, phone.forward to phone.opened.size)
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window ?: comes(Screen(1))))
        }
    }

    /** It came behind, and its window closes: no other one comes up for it. */
    @Test fun aLinkFromBehindWhoseWindowCloses() = test {
        for (mayCome in listOf(false, true)) process {
            val screen = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(screen)
            registry.commands.add(listOf(Delivery(link("heron"))), mayCome)
            val forward = phone.forward.size
            tasks = emptyList()
            registry.destroyed(screen, window, isFinishing = true, byApp = true)
            assertEquals(forward to if (mayCome) 1 else 0, phone.forward.size to phone.opened.size)
            // The person is at Plain again, without a new link.
            assertEquals(true, registry.commands.add(emptyList(), mayCome = true))
            assertEquals(1, phone.opened.size)
            val next = Screen(2)
            comes(next, copy = phone.opened[0].asCopy())
            assertEquals("once", listOf(link("heron")), next.got)
        }
    }

    /** Known before the window draws: with a command it shows neither the last tab nor the field. */
    @Test fun whetherAWindowComesWithACommand() = test {
        process {
            val copy = Delivery(link("heron")).asCopy()
            assertEquals("a start from the launcher", false, registry.commands.awaits(null))
            assertEquals("a copy that a dead process left", true, registry.commands.awaits(copy))
            comes(Screen(1), copy = copy)
            settled()
            assertEquals("it has run", false, registry.commands.awaits(copy))
        }
        process {
            registry.commands.add(Delivery(link("heron")))
            assertEquals("a link woke the window, which has no copy", true, registry.commands.awaits(null))
            assertEquals("a new window's own", true, registry.commands.awaits(phone.opened[0].asCopy()))
            comes(Screen(1))
            assertEquals("the next window", false, registry.commands.awaits(null))
        }
    }

    @Test fun whatHasNoWindowIsSaid() = test {
        process {
            assertEquals(false, registry.commands.add(listOf(Delivery(link("heron"))), mayCome = false))
            comes(Screen(1))
            assertEquals(true, registry.commands.add(listOf(Delivery(link("egret"))), mayCome = false))
        }
    }

    /** Made anew twice: the wait of the first time says nothing about the second. */
    @Test fun aWindowMadeAnewTwice() = test {
        process {
            fun screen() = Screen(1, isPrivate = true).apply { leaving = CompletableDeferred() }
            var screen = screen()
            val window = comes(screen)
            registry.commands.add(Delivery(link("heron")))
            registry.destroyed(screen, window, isFinishing = false, byApp = false, isChanging = true)
            screen = screen()
            registry.created(screen, SavedWindow(window, isPrivate = true))
            registry.arrived(screen, window, null)
            val other = comes(Screen(2), isNewWindow = true)
            val first = waits.removeAt(0).second
            registry.destroyed(screen, window, isFinishing = false, byApp = false, isChanging = true)
            first.complete(Unit)
            yield()
            assertEquals(emptyList<String>(), addresses(other))
            assertEquals("a wait of its own", 1, waits.size)
            passWaits()
            settled()
            assertEquals(1, addresses(other).size)
        }
    }

    /** Its window comes after another one took the link, and after a hundred more. */
    @Test fun aLateCopyAfterManyLinks() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            time += 11.seconds
            val screen = Screen(1)
            comes(screen)
            registry.commands.add(List(150) { Delivery(link("egret$it")) })
            settled()
            val late = Screen(2)
            comes(late, copy = phone.opened[0].asCopy(), isNewWindow = true)
            settled()
            assertEquals(151 to 0, screen.got.size to late.got.size)
        }
    }

    /** The window is covered before it was ever drawn: without a link that reads nothing. */
    @Test fun aWindowThatLeavesBeforeItsFirstFrame() = test {
        process {
            val screen = Screen(1).apply { frame = CompletableDeferred() }
            comes(screen)
            val before = underWay().size
            registry.left()
            assertEquals("something was begun", before, underWay().size)
            yield()
            assertEquals(0, openings)
            screen.frame!!.complete(Unit)
            registry.cameToFront()
            registry.left()
            settled()
            assertTrue(openings > 0)
        }
    }

    // A link and the end of the process (A1.6)

    /** The next process, opened by its icon, has these tabs, and the last one in front. */
    private suspend fun CoroutineScope.assertThere(vararg names: String) = process {
        val window = comes(Screen(9))
        settled()
        assertEquals(names.map { "https://$it.example/" }, addresses(window))
        assertEquals("https://${names.last()}.example/", registry.store.selectedTabID(window)?.let { registry.store.tabs[it]?.url })
    }

    /** The person went home before a window was asked for. */
    @Test fun aLinkWithoutAWindowIsThereAtTheNextStart() = test {
        process {
            registry.commands.add(listOf(Delivery(link("heron")), Delivery(link("egret"))), mayCome = false)
            settled()
            assertEquals("Plain comes up by itself", emptyList<Int>() to 0, phone.forward to phone.opened.size)
        }
        assertThere("heron", "egret")
        process {
            registry.commands.add(listOf(Delivery(link("bittern"))), mayCome = false)
            settled()
        }
        assertThere("heron", "egret", "bittern")
    }

    /** The same, and the process lives: the window that comes shows it, and there is one tab. */
    @Test fun aLinkThatWasKeptOpensOnce() = test {
        for (isNewWindow in listOf(false, true)) {
            process {
                comes(Screen(1))
                registry.left()
                settled()
            }
            process {
                registry.commands.add(listOf(Delivery(link("heron"))), mayCome = false)
                settled()
                val screen = Screen(2)
                val window = comes(screen, isNewWindow = isNewWindow)
                settled()
                assertEquals(listOf(link("heron")), screen.got)
                assertEquals("where the person is", registry.store.selectedTabID(window), registry.store.tabs.values.single { it.url == "https://heron.example/" }.id)
                registry.store.close(registry.store.selectedTabID(window)!!)
                registry.left()
                settled()
            }
        }
    }

    /** A window that comes in time sends the link to its app. One that comes after the link was kept shows its page: the person went home, and wants Plain now. */
    @Test fun aLinkThatWasKeptDoesNotGoToItsApp() = test {
        process {
            owned += link("heron").url
            registry.commands.add(Delivery(link("heron")))
            val window = comes(Screen(1))
            settled()
            assertEquals(listOf(link("heron").url) to emptyList<String>(), given to addresses(window))
        }
        for (isNewWindow in listOf(false, true)) process {
            owned += link("heron").url
            val sent = Delivery(link("heron"))
            registry.commands.add(sent)
            yield()
            passWaits()
            settled()
            assertEquals("kept", listOf(sent.id), registry.store.tabs.keys.toList())
            val window = comes(Screen(2), isNewWindow = isNewWindow)
            settled()
            assertEquals(emptyList<String>(), given)
            assertEquals(sent.id, registry.store.selectedTabID(window))
            assertEquals(false, links.offersRedirects(sent.id))
            registry.store.close(sent.id)
            registry.left()
            settled()
        }
    }

    /** The window left the screen with links still in the queue, and each has its tab. The person closes them before the queue has come to them. */
    @Test fun aKeptLinkThatWasClosedStaysClosed() = test {
        process {
            val screen = Screen(1).apply { leaving = CompletableDeferred() }
            val window = comes(screen)
            registry.commands.add(listOf("heron", "egret", "ibis").map { Delivery(link(it)) })
            registry.left()
            while (addresses(window).size < 3) yield()
            val egret = registry.store.tabs.values.single { it.url == "https://egret.example/" }.id
            registry.store.close(registry.store.tabs.keys.filter { it != egret })
            registry.commands.add(Delivery(link("bittern")))
            registry.left()
            while (addresses(window).size < 2) yield()
            assertEquals("the window leaves again", listOf("https://egret.example/", "https://bittern.example/"), addresses(window))
            screen.leaving!!.complete(Unit)
            settled()
            assertEquals(listOf("https://egret.example/", "https://bittern.example/"), addresses(window))
            assertEquals(listOf("egret", "bittern").map(::link), screen.got)
        }
    }

    /** The person closed the window before they saw the link, and the tab went with it. The link waits for the sheet of the other window, and opens there. */
    @Test fun aKeptLinkOfAClosedWindowComesInTheOther() = test {
        process {
            val other = Screen(1).apply { leaving = CompletableDeferred() }
            val home = comes(other)
            val screen = Screen(2).apply { frame = CompletableDeferred() }
            val window = comes(screen, isNewWindow = true)
            val sent = Delivery(link("heron"))
            registry.commands.add(sent)
            registry.left()
            while (sent.id !in registry.store.tabs) yield()
            assertEquals(window, registry.store.windowID(sent.id))
            tasks = listOf(1)
            registry.destroyed(screen, window, isFinishing = true, byApp = false)
            time += FixedChoices.windowGoneLook
            registry.cameToFront()
            assertEquals("its tab went with it", emptySet<Any>(), registry.store.tabs.keys)
            other.leaving!!.complete(Unit)
            settled()
            assertEquals(listOf("https://heron.example/") to listOf(link("heron")), addresses(home) to other.got)
        }
    }

    /** It was kept in the window of before, whose task is still there, and a new one comes. */
    @Test fun norFromAnotherWindow() = test {
        process {
            comes(Screen(1))
            registry.left()
            settled()
        }
        process {
            tasks = listOf(1)
            owned += link("heron").url
            val sent = Delivery(link("heron"))
            registry.commands.add(listOf(sent), mayCome = false)
            settled()
            val home = registry.store.windowID(sent.id)
            assertNotNull(home)
            val window = comes(Screen(2), isNewWindow = true)
            settled()
            assertNotEquals(home, window)
            assertEquals(emptyList<String>(), given)
            assertEquals(window to sent.id, registry.store.windowID(sent.id) to registry.store.selectedTabID(window))
        }
    }

    /** A window that is asked for has the phone for itself. One that does not come leaves the link without. */
    @Test fun aLinkWhoseWindowDoesNotComeIsThereAtTheNextStart() = test {
        for (hasTask in listOf(true, false)) {
            val name = if (hasTask) "heron" else "egret"
            process {
                if (hasTask) tasks = listOf(7)
                registry.commands.add(Delivery(link(name)))
                yield()
                assertEquals("nothing is read beside a start", 0, openings)
                passWaits()
                settled()
            }
            if (hasTask) assertThere("heron") else assertThere("heron", "egret")
        }
    }

    /** Android brings such a window back with its state, and then the copy in its intent does not count. */
    @Test fun aLinkWhoseWindowWasNeverDrawnIsThereAtTheNextStart() = test {
        process {
            registry.commands.add(Delivery(link("heron")))
            comes(Screen(1).apply { frame = CompletableDeferred() })
            registry.left()
            while (registry.store.tabs.isEmpty()) yield()
            tabs.flush()
        }
        assertThere("heron")
    }

    /** `moveToFront` may do nothing and say nothing. The next link does not wait for that task: it opens a window, and all are there, once. */
    @Test fun aTaskThatIsNotWoken() = test {
        process {
            tasks = listOf(7)
            registry.commands.add(Delivery(link("heron")))
            time += 2.seconds
            registry.commands.add(Delivery(link("egret")))
            assertEquals("it may still come", 0, phone.opened.size)
            time += 1.seconds
            registry.commands.add(Delivery(link("bittern")))
            assertEquals(listOf(7) to 1, phone.forward to phone.opened.size)
            val screen = Screen(8)
            val window = comes(screen, copy = phone.opened[0].asCopy())
            settled()
            assertEquals(listOf("heron", "egret", "bittern").map(::link), screen.got)
            assertEquals(3, addresses(window).size)
            // It has a window now, and a task is woken again as ever.
            tasks = listOf(8)
            registry.destroyed(screen, window, isFinishing = false, byApp = false)
            registry.commands.add(Delivery(link("ibis")))
            assertEquals(listOf(7, 8), phone.forward)
        }
    }

    @Test fun whichWindowIsInUse() = test {
        process {
            assertEquals(false, registry.isInUse())
            val first = comes(Screen(1))
            val screen = Screen(2)
            val second = comes(screen, isNewWindow = true)
            // Android tells the new one before the old one, or after.
            registry.unused(first)
            assertEquals(true, registry.isInUse())
            registry.unused(second)
            assertEquals(false, registry.isInUse())
            registry.used(second)
            registry.destroyed(screen, second, isFinishing = true, byApp = true)
            assertEquals(false, registry.isInUse())
        }
    }

    /** The text size changes while the sheet closes: the old screen's sheet is never gone. */
    @Test fun aScreenReplacedWhileItCloses() = test {
        for (newOneIsCovered in listOf(false, true)) process {
            val screen = Screen(1).apply { layer.isOpen = true }
            val window = comes(screen)
            for (name in listOf("heron", "egret")) registry.commands.add(Delivery(link(name)))
            assertEquals(emptyList<String>(), addresses(window))
            screen.replace(isOpen = newOneIsCovered)
            if (newOneIsCovered) {
                assertEquals("the new screen is asked too", emptyList<String>(), addresses(window))
                screen.layer.goes()
            }
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
        }
    }

    // The copy in the intent, after the process died

    /** What is remembered has an end, and a copy that is still out is known without it. */
    @Test fun aLongFloodAndTheFirstCopy() = test {
        process {
            val all = List(150) { Delivery(link("heron$it")) }
            registry.commands.add(all)
            val screen = Screen(1)
            val window = comes(screen, copy = all[0].asCopy())
            settled()
            assertEquals(all.map { it.id }, registry.store.window(window)!!.tabIDs)
            registry.arrived(registry.live(window)!!, window, all[149].asCopy())
            settled()
            // A second run would select the same tab, so the tabs do not show it.
            assertEquals(150, screen.got.size)
        }
    }

    /** A link comes while the window is made. It has to wait for the older one in the window's intent. */
    @Test fun aLinkBeforeTheWindowHasArrived() = test {
        process {
            val screen = Screen(1)
            tasks = listOf(1)
            val window = registry.created(screen, null).id
            registry.commands.add(Delivery(link("egret")))
            assertEquals(emptyList<PlainCommand>(), screen.got)
            registry.arrived(screen, window, Delivery(link("heron")).asCopy())
            settled()
            assertEquals(listOf(link("heron"), link("egret")), screen.got)
        }
    }

    @Test fun aCopyOfAnUnknownCommandGoesFirst() = test {
        process {
            registry.commands.add(Delivery(link("egret")))
            val window = comes(Screen(1), copy = Delivery(link("heron")).asCopy())
            settled()
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
        }
    }

    /** Its tab was stored before the process died: that one is selected, whichever tab was in front. */
    @Test fun aSecondRunFindsItsTab() = test {
        val sent = Delivery(link("heron"))
        process {
            val window = comes(Screen(1))
            registry.commands.add(sent)
            registry.store.open("https://egret.example/", window = window)
            registry.left()
            settled()
        }
        val late = CompletableDeferred<Unit>()
        process({ late.await(); databases.main() }) {
            val window = comes(Screen(1), copy = sent.asCopy())
            assertEquals("it waits for the stored tabs", emptyList<String>(), addresses(window))
            late.complete(Unit)
            settled()
            assertEquals(sent.id, registry.store.selectedTabID(window))
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
        }
    }

    /** Its tab was stored, and the stored tabs cannot be read at first: it opens under its own id, and they meet as one. */
    @Test fun aCopyWithoutTheStoredTabs() = test {
        val sent = Delivery(link("heron"))
        process {
            comes(Screen(1))
            registry.commands.add(sent)
            registry.commands.add(Delivery(link("egret")))
            registry.left()
            settled()
        }
        var isBroken = true
        process({ if (isBroken) throw IOException() else databases.main() }) {
            val window = comes(Screen(1), copy = sent.asCopy())
            settled()
            assertEquals(listOf("https://heron.example/"), addresses(window))
            assertEquals(sent.id, registry.store.selectedTabID(window))
            isBroken = false
            registry.load()
            settled()
            assertEquals(listOf("https://heron.example/", "https://egret.example/"), addresses(window))
            assertEquals(sent.id, registry.store.selectedTabID(window))
            assertEquals(2, registry.store.tabs.size)
        }
    }

    // Private

    /** iOS at the pin, `arrivalTabContent`: "A private window stays private: the link opens in a new private tab". */
    @Test fun aLinkInAPrivateWindowIsAPrivateTab() = test {
        process {
            // Its last private tab was closed: no tab says so.
            val window = comes(Screen(1, isPrivate = true))
            registry.commands.add(Delivery(link("heron")))
            assertEquals(listOf("https://heron.example/"), addresses(window, isPrivate = true))
            assertEquals(emptyList<String>(), addresses(window))
            assertEquals(true, registry.store.window(window)!!.showsPrivate)
            assertEquals("nothing of it is put in an intent", emptyList<Delivery>(), phone.opened)
        }
    }

    /** Nobody would see it there. */
    @Test fun aLinkBehindTheLockIsAnOrdinaryTab() = test {
        process {
            val window = comes(Screen(1))
            registry.store.open("https://egret.example/", window = window, isPrivate = true)
            registry.isPrivateLocked = { true }
            registry.commands.add(Delivery(link("heron")))
            assertEquals(listOf("https://heron.example/"), addresses(window))
            assertEquals(1, addresses(window, isPrivate = true).size)
            assertEquals("and it is in front", false, registry.store.window(window)!!.showsPrivate)
        }
    }

    /** The store knows the mode before the screen follows. */
    @Test fun theTabInFrontDecides() = test {
        process {
            val window = comes(Screen(1))
            registry.store.open("https://egret.example/", window = window, isPrivate = true)
            registry.commands.add(Delivery(link("heron")))
            assertEquals(2, addresses(window, isPrivate = true).size)
        }
    }

    @Test fun aLinkThatAnAppOwnsMakesNoTab() = test {
        process {
            val window = comes(Screen(1))
            val sent = "https://song.example/1?si=x&fbclid=y"
            owned += sent
            registry.commands.add(Delivery(PlainCommand.Open(sent, LinkOrigin.OtherApp)))
            assertEquals("as it was sent", listOf(sent), given)
            assertEquals(emptyList<String>(), addresses(window))
            // The app hands it back: here it stays, for a minute.
            registry.commands.add(Delivery(PlainCommand.Open(sent, LinkOrigin.OtherApp)))
            assertEquals(1, given.size)
            assertEquals(listOf("https://song.example/1?si=x"), addresses(window))
            clock += 60.seconds
            registry.commands.add(Delivery(PlainCommand.Open(sent, LinkOrigin.OtherApp)))
            assertEquals(2, given.size)
        }
    }

    /** A widget or a shortcut: the person asked for Plain. */
    @Test fun whatThePersonAskedPlainForStaysHere() = test {
        process {
            val window = comes(Screen(1))
            owned += "https://song.example/1"
            registry.commands.add(Delivery(PlainCommand.Open("https://song.example/1", LinkOrigin.System)))
            assertEquals(emptyList<String>(), given)
            assertEquals(listOf("https://song.example/1"), addresses(window))
        }
    }

    @Test fun onlyAnOrdinaryTabOffersWhereItsLinkLeads() = test {
        for (isPrivate in listOf(false, true)) process {
            val window = comes(Screen(1, isPrivate = isPrivate))
            val delivery = Delivery(link("heron"))
            registry.commands.add(delivery)
            assertEquals(1, addresses(window, isPrivate).size)
            assertEquals("$isPrivate", !isPrivate, links.offersRedirects(delivery.id))
        }
    }

    @Test fun aLinkLosesWhatFollowsThePerson() = test {
        process {
            val window = comes(Screen(1))
            registry.commands.add(Delivery(PlainCommand.Open("https://heron.example/?a=1&fbclid=x", LinkOrigin.OtherApp)))
            assertEquals(listOf("https://heron.example/?a=1"), addresses(window))
        }
    }

    // The account

    @Test fun aChatOpensUnderItsAccountAlone() = test {
        for ((tag, wanted) in listOf("tag-a" to chat, "tag-b" to PlainCommand.OpenMessages, "" to PlainCommand.OpenMessages, null to PlainCommand.OpenMessages)) process {
            signedIn = { tag }
            val screen = Screen(1)
            comes(screen)
            registry.commands.add(Delivery(chat))
            assertEquals("$tag", listOf(wanted), screen.got)
        }
    }

    @Test fun anotherAccountWhileItWaited() = test {
        process {
            val screen = Screen(1).apply { leaving = CompletableDeferred() }
            signedIn = { "tag-a" }
            comes(screen)
            registry.commands.add(Delivery(chat))
            signedIn = { "tag-b" }
            screen.leaving!!.complete(Unit)
            assertEquals(listOf<PlainCommand>(PlainCommand.OpenMessages), screen.got)
        }
    }

    @Test fun eachCommandOfAnAccountIsCompared() = test {
        val all = listOf(
            chat, PlainCommand.OpenChatByRef("r", null, null, "tag-a"), PlainCommand.OpenRequests("r", "tag-a"), PlainCommand.OpenNotices("tag-a"),
            PlainCommand.OpenSite("heron.example", "tag-a"), PlainCommand.OpenCommentThread("c", "m", "tag-a"),
        )
        for (command in all) {
            assertEquals(command, command.seenBy { "tag-a" })
            assertEquals(PlainCommand.OpenMessages, command.seenBy { "tag-b" })
        }
        val empty = PlainCommand.OpenNotices("")
        assertEquals("an empty tag is none", PlainCommand.OpenMessages, empty.seenBy { "" })
        for (command in listOf(PlainCommand.NewTab, link("heron"), PlainCommand.OpenChat("c1"))) assertEquals(command, command.seenBy { error("nobody asks") })
    }

    // The doors

    @Test fun whatTheOpenDoorTakes() {
        val door = OpenDoor(scheme = "plainbrowser.dev", isDebugBuild = false)
        assertEquals(link("heron"), door.command("https://heron.example/"))
        assertEquals(PlainCommand.NewTab, door.command("plainbrowser.dev://new-tab"))
        assertEquals("whoever says so, it is another app", link("heron"), door.command("plainbrowser.dev://open?url=https%3A%2F%2Fheron.example%2F"))
        assertEquals(PlainCommand.NewPrivateTab, door.command("plainbrowser.dev://private-tab"))
        val most = "https://heron.example/".padEnd(FixedChoices.doorAddressLimit, 'a')
        assertEquals("the longest", most, (door.command(most) as PlainCommand.Open).url)
        assertEquals("one more opens nothing", null, door.command(most + "a"))
        assertTrue(door.command("https://bücher.example/") == PlainCommand.Open("https://xn--bcher-kva.example/", LinkOrigin.OtherApp))
        for (address in listOf(
            null, "", "plainbrowser://new-tab", "plain-row://tag/1/open/chat/${UUID(1, 1)}/", "file:///sdcard/a.html", "content://media/1", "javascript:alert(1)",
            "data:text/html,x", "intent://heron.example/#Intent;scheme=https;end", "about:blank", "blob:https://heron.example/1", "view-source:https://heron.example/", "plain-window:${UUID(1, 1)}",
            "plainbrowser.dev://open?url=file%3A%2F%2F%2Fsdcard%2Fa", "plainbrowser.dev://open?url=plain-row%3A%2F%2Ftag",
        )) assertEquals("$address", null, door.command(address))
    }

    @Test fun whatTheClosedDoorTakes() {
        val door = RowDoor(scheme = "plainbrowser.dev", isDebugBuild = false)
        assertEquals(PlainCommand.OpenNotices("tag"), door.command("plain-row://tag/1/open/notices//"))
        assertEquals(PlainCommand.NewTab, door.command("plainbrowser.dev://new-tab"))
        assertEquals("the person asked for Plain", PlainCommand.Open("https://heron.example/", LinkOrigin.System), door.command("plainbrowser.dev://open?url=https%3A%2F%2Fheron.example%2F"))
        for (address in listOf(null, "", "https://heron.example/", "plainbrowser://new-tab", "plain-window:x")) assertEquals("$address", null, door.command(address))
    }

    /** Which intent of a window may bring a copy. */
    @Test fun whenACopyCounts() {
        val own = "com.plainbrowser.app.BrowserActivity"
        assertEquals(true, CommandCopy.counts(own, isRestored = false, isFromRecents = false))
        assertEquals("an alias is open to all", false, CommandCopy.counts("com.plainbrowser.app.IconDawn", isRestored = false, isFromRecents = false))
        assertEquals(false, CommandCopy.counts(null, isRestored = false, isFromRecents = false))
        assertEquals(false, CommandCopy.counts(own, isRestored = true, isFromRecents = false))
        assertEquals(false, CommandCopy.counts(own, isRestored = false, isFromRecents = true))
    }

    /** Only a web link has a copy: its address and nothing else. Nothing of an account, and no word somebody searched for. */
    @Test fun whatACopyHolds() {
        assertEquals("https://heron.example/", CommandCopy.address(link("heron")))
        for (command in listOf(chat, PlainCommand.Search("heron"), PlainCommand.NewPrivateTab, PlainCommand.OpenSite("heron.example", "t"))) assertEquals(null, CommandCopy.address(command))
        assertEquals("Android ends an app that hands over too much", null, CommandCopy.address(PlainCommand.Open("https://heron.example/" + "a".repeat(9_000))))
    }
}
