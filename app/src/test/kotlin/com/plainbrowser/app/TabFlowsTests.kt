package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabFlowsTests {
    private val store = TabStore()
    private val window = store.windows[0].id
    private val flows = TabFlows(store)

    /** Every value goes to the list in the same step in which the store changes. */
    private fun <T> CoroutineScope.collect(flow: Flow<T>, into: MutableList<T>) =
        launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { flow.collect { into += it } }

    @Test fun whoBeginsAgainGetsTheNewest() = runBlocking {
        val first = store.open(window = window)
        val seen = mutableListOf<List<TabID>>()
        val ids = flows.tabIDs(window, isPrivate = false)
        val job = collect(ids, seen)
        val second = store.open(window = window)
        store.move(second, 0)
        assertEquals(listOf(listOf(first), listOf(first, second), listOf(second, first)), seen)
        job.cancel()
        store.close(first)
        val third = store.open(window = window)
        assertEquals(3, seen.size)
        seen.clear()
        val again = collect(ids, seen)
        assertEquals(listOf(listOf(second, third)), seen)
        again.cancel()
    }

    @Test fun aListSaysNothingOfOtherChanges() = runBlocking {
        val first = store.open(window = window)
        val second = store.open(window = window)
        val seen = mutableListOf<List<TabID>>()
        val job = collect(flows.tabIDs(window, isPrivate = false), seen)
        store.select(first)
        store.updatePage(second, "https://example.com/", "Example")
        val secret = store.open(window = window, isPrivate = true)
        store.open(window = store.addWindow())
        assertEquals(listOf(listOf(first, second)), seen)
        val secrets = mutableListOf<List<TabID>>()
        val other = collect(flows.tabIDs(window, isPrivate = true), secrets)
        store.close(secret)
        assertEquals(listOf(listOf(secret), emptyList()), secrets)
        job.cancel()
        other.cancel()
    }

    @Test fun aWindowThatIsNotThereIsNull() {
        val id = store.addWindow()
        val flow = flows.window(id)
        assertEquals(id, flow.value?.id)
        store.closeWindow(id)
        assertNull(flow.value)
        store.addWindow(id)
        assertEquals(id, flow.value?.id)
    }

    @Test fun aWindowThatWentLeavesNothingBehind() {
        val held = store.addWindow().let { id -> flows.window(id).also { store.closeWindow(id) } }
        fun comesAndGoes() { val id = store.addWindow(); val _ = flows.window(id); store.closeWindow(id) }
        repeat(50) { comesAndGoes() }
        // The collector says nothing: each round asks it, and the next window that goes looks.
        var rounds = 0
        while (flows.count > 2 && rounds < 100) { System.gc(); comesAndGoes(); rounds += 1 }
        assertTrue("${flows.count} flows after $rounds rounds", flows.count <= 2)
        assertNull(held.value)
    }

    /** The stored session brings a store of its own (`AppTabs`): whoever listens goes on with it. */
    @Test fun theFlowsGoOnWithTheNextStore() = runBlocking {
        val seen = mutableListOf<List<TabID>>()
        val job = collect(flows.tabIDs(window, isPrivate = false), seen)
        val next = TabStore()
        next.addWindow(window)
        val tab = next.open(window = window)
        flows.follow(next)
        store.open(window = window)
        val last = next.open(window = window)
        assertEquals(listOf(emptyList(), listOf(tab), listOf(tab, last)), seen)
        job.cancel()
    }

    @Test fun everyWindowHearsWhatCanComeBack() = runBlocking {
        val seen = mutableListOf<Int>()
        val job = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { flows.recentlyClosed.collect { seen += it.size } }
        store.close(store.open(url = "https://a.example/", window = store.addWindow()))
        store.close(store.open(window = window, isPrivate = true))
        store.reopenLastClosed()
        assertEquals(listOf(0, 1, 0), seen)
        flows.follow(TabStore().also { next -> next.close(next.open(url = "https://b.example/")) })
        assertEquals(listOf(0, 1, 0, 1), seen)
        job.cancel()
    }
}
