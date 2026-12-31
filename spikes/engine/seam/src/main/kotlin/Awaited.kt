package com.plainbrowser.spike.engine

/** Things that all have to come before something begins, in any order. It knows what is missing, so that a wait that runs out can say what it waited for. */
class Awaited(vararg names: String, private val then: () -> Unit) {
    private val open = names.toMutableSet()

    /** Those that have not come, in the order they were named. Empty: it has begun. */
    val missing: List<String> get() = open.toList()

    /** Begins with the last one, once. */
    fun came(name: String) {
        if (open.remove(name) && open.isEmpty()) then()
    }
}
