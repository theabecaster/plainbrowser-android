package com.plainbrowser.testing.webcontract

import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageState
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** The one engine of a run, from the factory that the engine's module names. It knows the seam alone. Main thread, but for its beginning and [close]. */
class EngineRule(private val factory: EngineFactory, private val profile: () -> String) : AutoCloseable {
    private val open = mutableListOf<EnginePage>()

    init {
        check(isTaken.compareAndSet(false, true)) { "there is one engine in a run" }
    }

    suspend fun prepare() {
        val trouble = suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } }
        check(trouble == null) { "the engine cannot be used here: $trouble" }
    }

    fun page(parent: PageParent) = EnginePage(factory, profile()).also {
        open += it
        it.whenItOpens = { child(it) }
        it.goTo(parent)
    }

    /** The window that the page [from] opens. It stands in the same place. */
    internal fun child(from: EnginePage) = EnginePage(factory, profile()).also {
        open += it
        it.goTo(from.parent)
    }

    fun closePages() {
        open.forEach { it.close() }
        open.clear()
    }

    /** Its pages are closed by now. */
    override fun close() = isTaken.set(false)

    private companion object {
        val isTaken = AtomicBoolean()
    }
}

/** A page view, and what it told. */
class EnginePage(factory: EngineFactory, profile: String) : EngineViewEvents {
    val states = mutableListOf<PageState>()
    val refused = mutableListOf<Pair<String, Boolean>>()
    val now get() = states.lastOrNull() ?: PageState()
    private val view: EngineView = factory.view(this, profile)
    internal var parent: PageParent? = null

    /** What the shell and the history would hear. */
    val visits = mutableListOf<String>()
    override fun visited(address: String, title: String) { visits += address }

    /** The answers to what the page asks, in their order. */
    val answers = ArrayDeque<Any?>()
    @Suppress("UNCHECKED_CAST")
    override fun <A> asks(question: PageQuestion<A>, answer: (A) -> Unit) = answer(answers.removeFirst() as A)

    val windows = mutableListOf<EnginePage>()
    internal var whenItOpens: () -> EnginePage = { error("no window is wanted of it") }
    override fun opensWindow(): EngineView = whenItOpens().also { windows += it }.view

    override fun changed(state: PageState) { states += state }
    override fun progressed(value: Double) = Unit
    override fun refused(address: String, isThere: Boolean, by: Any?) { refused += address to isThere }
    override fun died() = throw AssertionError("the page's process is gone")

    /** As the pool does it. Null: into no window. */
    fun goTo(next: PageParent?) {
        parent?.remove(view)
        view.hostIn(next)
        next?.add(view, 0, below = false)
        parent = next
    }

    /** The view, for what [EngineView] asks of the pool. */
    fun <T> tell(act: EngineView.() -> T): T = view.act()

    fun close() {
        goTo(null)
        view.close()
    }
}

/** Stops one page, when a case says so. Until then no load is asked about, as in an app without rules. */
class OneRule : PageRules {
    @Volatile var stopped: String? = null
    override val hasAny get() = stopped != null
    override fun stops(address: String) = address == stopped
}
