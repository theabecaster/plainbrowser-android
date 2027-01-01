package com.plainbrowser.engine.web

/**
 * Tells whether a page answered a form. The engine's word of a navigation [N] does not name its method, only the request does, and nothing ties the two together. So every
 * load counts as a form's that has one sent to its address while it is under way or shortly before it begins. That may be one too many, and never one too few: a form that
 * is asked for again may cost money.
 *
 * It rests on this, which `FormOrderTests` watches: a page's request comes before its end, and its begin is told within that short time after the request, in a process
 * that runs. Any thread.
 *
 * @param later does it once the short time is over
 */
class FormAnswers<N : Any>(private val later: (() -> Unit) -> Unit) {
    private class Load<N>(val navigation: N, val address: String, val isReturn: Boolean, var isForms: Boolean) { var isSentOn = false }

    private val underWay = ArrayList<Load<N>>()

    /** Where forms were sent to a short time ago: an address for each. */
    private val fresh = ArrayList<String>()

    /** Where a load is being sent on to, until the next word of any load. */
    private var onward: String? = null

    /** @param isReturn to a page of the engine's list, which knows what it is */
    @Synchronized fun started(navigation: N, address: String, isReturn: Boolean = false) {
        onward = null
        val place = address.substringBefore('#')
        underWay += Load(navigation, place, isReturn, isForms = place in fresh)
    }

    /** The page itself, and not a frame in it, is asked for at [address]. */
    @Synchronized fun requested(address: String, isForm: Boolean) {
        if (!isForm) return
        val place = address.substringBefore('#')
        for (load in underWay) if (load.address == place) load.isForms = true
        fresh += place
        later { forget(place) }
    }

    @Synchronized private fun forget(place: String) { fresh -= place }

    /** The server sends a load on to [address], [byAddress] if nothing of a form goes there. Which load it is, only the next word says. */
    @Synchronized fun leadsOn(address: String, byAddress: Boolean) { onward = address.takeIf { byAddress }?.substringBefore('#') }

    /** [navigation] is the one that was sent on, to [address]. While two are under way the word before may have been for the other, and nothing changes. */
    @Synchronized fun sentOn(navigation: N, address: String) {
        val isIt = onward == address.substringBefore('#')
        onward = null
        if (isIt) underWay.singleOrNull()?.takeIf { it.navigation === navigation }?.isSentOn = true
    }

    /** [navigation] is over. True: if a page came, it answered a form. */
    @Synchronized fun ended(navigation: N): Boolean {
        onward = null
        val load = underWay.find { it.navigation === navigation } ?: return false
        underWay -= load
        return load.isForms && !load.isSentOn && !load.isReturn
    }
}
