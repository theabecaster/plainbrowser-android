package com.plainbrowser.engine.web.scripts

/** A script that runs in every document of a tab, or in the main frame's alone. */
class PageScript(val name: String, val world: ScriptWorld, val atEnd: Boolean, val mainFrameOnly: Boolean, val source: String)

/** The files of the script tool (`tools/web-scripts/`), as an app has them. Reads on the caller's thread: never the main one. */
class ShippedScripts(private val read: (String) -> String) {
    private class Line(val world: ScriptWorld, val atEnd: Boolean, val mainFrameOnly: Boolean)

    /** The document scripts. One of them may also be called, under the same name and for other frames. */
    private val index = lines("index.tsv").filter { it[2].startsWith("document ") }.associate { (name, world, runs, frames) -> name to Line(worldNamed(world), runs == "document end", frames == "main") }
    private val orders = lines("orders.tsv").associate { (kind, names) -> kind to names.split(',') }

    /** The handlers that a world's scripts call, and whether the app answers them. */
    val handlers: Map<ScriptWorld, Map<String, Boolean>> =
        lines("handlers.tsv").groupBy({ worldNamed(it[0]) }, { it[1] to (it[2] == "replies") }).mapValues { it.value.toMap() }

    /** The document scripts of a kind of tab, in the order in which they run. */
    fun of(kind: TabScripts): List<PageScript> = checkNotNull(orders[kind.title]) { "no order for ${kind.title}" }.map { name ->
        val line = checkNotNull(index[name]) { "no script $name" }
        PageScript(name, line.world, line.atEnd, line.mainFrameOnly, text(name))
    }

    /** The text of one script, for a call. */
    fun text(name: String): String = read("scripts/$name.js")

    /** One of our own files: the bridges. */
    fun own(name: String): String = read(name)

    private fun lines(name: String) = read(name).lines().filter { it.isNotEmpty() }.map { it.split('\t') }
    private fun worldNamed(title: String) = checkNotNull(ScriptWorld.named(title)) { "no world $title" }
}

/** The kinds of tab that differ in their scripts, by the names of `contract/web-scripts/install-order.json`. */
enum class TabScripts(val title: String) {
    REGULAR("regular tab"), PRIVATE("private tab"), REGULAR_WITHOUT_PASSKEYS("regular tab, passkeys off"), PRIVATE_WITHOUT_PASSKEYS("private tab, passkeys off");

    val isPrivate get() = this == PRIVATE || this == PRIVATE_WITHOUT_PASSKEYS
}
