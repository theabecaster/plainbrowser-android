package com.plainbrowser.core.browsercore

/** What the side pane shows. */
enum class SidePaneSection { Reader, Find, History, Messages }

/** Why a call changes the side pane. Every caller has to say it. */
sealed interface PaneCause {
    /** The person's own input now (a tap, a gesture, a menu, a key). It applies, and work begun before it is late. */
    data object User : PaneCause

    /** Deferred work that ends after a wait. It applies only if [ticket] is still current; [door] names it for the signpost. */
    data class Late(val ticket: IntentGate.Ticket, val door: String) : PaneCause {
        override fun toString() = "Late"
    }
}

/**
 * The side pane's state in one window (`SidePaneUIState` in ShellUI/BrowserViewController+SidePane.swift): whether the person opened it, what it
 * shows, its width and Full Width.
 *
 * [isRequested] and [section] are the window's one answer to "what is open at the side", and so to "is Messages open"; nothing else stores it. They
 * and the width change only here, and every real change makes older deferred work late.
 *
 * @param onStale work whose pane effect was dropped, by its door
 */
class SidePaneGate(private val onStale: (String) -> Unit = {}) {
    /** The width the person chose and Full Width, noted as a move begins, before the spring ends in [restWidth] and [takesOver]. */
    data class WidthChoice(val restWidth: SidePaneWidth = SidePaneWidth.Narrow, val takesOver: Boolean = false)

    /** The person opened it. It shows where the layout allows ([DuoLayout.sidePaneColumn]), and comes back there after a fold. */
    var isRequested = false
        private set
    var section = SidePaneSection.Reader
        private set
    var restWidth = SidePaneWidth.Narrow
        private set
    var takesOver = false
        private set
    var widthChoice = WidthChoice()
        private set

    /** The window draws what follows from the state, in the same turn as the change. */
    var onChange: () -> Unit = {}

    private val intents = IntentGate()

    /** For work that finishes after a wait. */
    fun ticket(): IntentGate.Ticket = intents.ticket()

    fun isCurrent(ticket: IntentGate.Ticket): Boolean = intents.isCurrent(ticket)

    /** True when [cause] may change the pane now. Late work that was overtaken is reported. */
    fun allows(cause: PaneCause): Boolean = when (cause) {
        PaneCause.User -> true
        is PaneCause.Late -> intents.isCurrent(cause.ticket).also { if (!it) onStale(cause.door) }
    }

    /**
     * The one way they change together, so nothing ever sees half a change (a pane asked for on Reader never passes through "open on Messages").
     * False where [cause] may not, and then nothing changes.
     */
    fun set(
        requested: Boolean = isRequested, section: SidePaneSection = this.section, restWidth: SidePaneWidth = this.restWidth,
        takesOver: Boolean = this.takesOver, cause: PaneCause,
    ): Boolean {
        if (!allows(cause)) return false
        val choice = WidthChoice(restWidth, takesOver)
        val requestChanged = requested != isRequested || section != this.section
        val widthChanged = restWidth != this.restWidth || takesOver != this.takesOver
        if (!requestChanged && !widthChanged && choice == widthChoice) return true
        isRequested = requested
        this.section = section
        commitSettledWidth(restWidth, takesOver)
        intents.request()
        if (requestChanged) onChange()
        return true
    }

    /** Notes a width or Full Width as a move or settle begins, so late work answering mid-spring cannot undo the choice. */
    fun chooseWidth(restWidth: SidePaneWidth = widthChoice.restWidth, takesOver: Boolean = widthChoice.takesOver, cause: PaneCause): Boolean {
        if (!allows(cause)) return false
        val next = WidthChoice(restWidth, takesOver)
        if (next != widthChoice) {
            widthChoice = next
            intents.request()
        }
        return true
    }

    /** A finger takes the divider (called once, never on its moves), so late work answering mid-drag cannot change the pane. */
    fun beginUserWidthDrag(cause: PaneCause): Boolean {
        if (!allows(cause)) return false
        intents.request()
        return true
    }

    /** The end of a settle whose choice was already noted through [chooseWidth] or [beginUserWidthDrag]. */
    fun commitSettledWidth(restWidth: SidePaneWidth = this.restWidth, takesOver: Boolean = this.takesOver) {
        this.restWidth = restWidth
        this.takesOver = takesOver
        reconcileWidthChoice()
    }

    /** A settle was cancelled before it ended: the same choice again counts as new. */
    fun reconcileWidthChoice() {
        widthChoice = WidthChoice(restWidth, takesOver)
    }

    /** The saved state, once at launch, before anything else. A cold launch's link keeps its ticket. */
    fun restore(
        requested: Boolean = isRequested, section: SidePaneSection = this.section, restWidth: SidePaneWidth = this.restWidth,
        takesOver: Boolean = this.takesOver,
    ) {
        commitSettledWidth(restWidth, takesOver)
        val requestChanged = requested != isRequested || section != this.section
        isRequested = requested
        this.section = section
        if (requestChanged) onChange()
    }

    /** The layout alone changes it (a narrow window cannot show Messages under a sheet): no deferred work, so no cause. */
    fun reconcileForLayout(requested: Boolean = isRequested, takesOver: Boolean = this.takesOver) {
        val requestChanged = requested != isRequested
        isRequested = requested
        this.takesOver = takesOver
        widthChoice = widthChoice.copy(takesOver = takesOver)
        if (requestChanged) onChange()
    }

    /** Ends deferred work: always [content], and [pane] only if its ticket is still current. */
    fun finish(work: LateWork, door: String, content: () -> Unit, pane: () -> Unit): Boolean = work.finish(intents, content, pane, door, onStale)
}
