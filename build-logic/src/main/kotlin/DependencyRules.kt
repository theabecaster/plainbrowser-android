/** One row of `gradle/dependency-table.tsv`. */
data class TableRow(val verdict: String, val coordinate: String, val modules: List<String>, val scope: String, val why: String)

/** One row of `gradle/brought-along.tsv`: a library we do not name, and the libraries that may bring it. */
data class BroughtRow(val coordinate: String, val by: List<String>)

/** A dependency that a module's own build file names. */
data class Declared(val coordinate: String, val scope: String)

/**
 * A library on a classpath. [by] are the libraries that a build file of ours names and that lead to it, itself included
 * when it is named. [licenses] is "name|address" each, or null in tests, whose licences are not checked.
 */
data class Resolved(val coordinate: String, val scope: String, val by: Set<String>, val licenses: List<String>?)

/**
 * The rules of docs/plan/01 section 2.8, without Gradle. Scopes: main (ships), debug (every other build of the app),
 * test, and processor (runs in the compiler).
 */
class DependencyRules(table: String, broughtAlong: String, licenses: String) {
    val rows = lines(table).map { line ->
        val cells = line.split('\t')
        require(cells.size == 5) { "dependency-table.tsv: 5 cells expected in: $line" }
        require(cells[0] in setOf("allow", "closed", "reject")) { "dependency-table.tsv: unknown verdict in: $line" }
        require(cells[0] == "reject" || '*' !in cells[1]) { "dependency-table.tsv: only a rejected row may have a *: $line" }
        TableRow(cells[0], cells[1], cells[2].split(','), cells[3], cells[4])
    }
    val brought = lines(broughtAlong).map { line ->
        val cells = line.split('\t')
        require(cells.size == 3 && '*' !in cells[0] + cells[1]) { "brought-along.tsv: 3 cells and no * expected in: $line" }
        BroughtRow(cells[0], cells[1].split(','))
    }
    private val licenseRows = lines(licenses).map { it.split('\t') }
    private val spdx = licenseRows.filter { it[0] != CLOSED_GROUP }.associate { (id, name) -> normal(name) to id }
    private val closedGroups = licenseRows.filter { it[0] == CLOSED_GROUP }.map { it[1] }

    /** What is wrong with a declared dependency, or null. */
    fun checkDeclared(module: String, declared: Declared): String? {
        val (coordinate, scope) = declared
        rejection(coordinate)?.let { return it }
        val known = known(coordinate).ifEmpty { return "$coordinate is not in the dependency table" }
        val usable = known.filter { fitsScope(it, scope) }
        if (usable.isEmpty()) return "$coordinate is in the dependency table for ${known.first().scope} only"
        if (usable.none { row -> row.modules.any { fits(it, module) } }) {
            return "$coordinate may be declared only in ${usable.flatMap { it.modules }.distinct().joinToString()}"
        }
        return null
    }

    /** What is wrong with a library on a classpath, whoever named it, or null. */
    fun checkResolved(module: String, found: Resolved): String? {
        val (coordinate, scope, by, licenses) = found
        val through = "brought along by ${by.joinToString()}"
        val approved = brought.filter { it.coordinate == coordinate }.flatMap { it.by }
        val others = by - coordinate
        // An approval for what tests bring along opens nothing in a build of the app.
        val excused = others.isNotEmpty() && approved.containsAll(others) && others.all { bringer -> known(bringer).any { fitsScope(it, scope) } }
        if (!excused) {
            rejection(coordinate)?.let { return "$it ($through)" }
            val known = known(coordinate)
            if (known.isNotEmpty() && known.none { fitsScope(it, scope) }) {
                return "$coordinate is in the dependency table for ${known.first().scope} only ($through)"
            }
        }
        // Known by its group or its row first: a POM that names an open licence opens nothing.
        if (isClosed(coordinate)) closedFault(module, found, excused, through)?.let { return it }
        if (licenses == null) return null
        if (licenses.isEmpty()) return "$coordinate names no licence ($through)"
        val ids = licenseIds(licenses)
            ?: return "$coordinate has a licence that is not allowed: ${licenses.joinToString { it.trim('|') }} ($through)"
        return if (CLOSED in ids) closedFault(module, found, excused, through) else null
    }

    /** The one answer to "is this closed code": Google's groups in licenses.tsv, and the rows that the table marks closed. */
    fun isClosed(coordinate: String) = coordinate.substringBefore(':').let { group ->
        closedGroups.any { group == it || group.startsWith("$it.") } || rows.any { it.verdict == "closed" && it.coordinate == coordinate }
    }

    private fun closedFault(module: String, found: Resolved, excused: Boolean, through: String): String? {
        val (coordinate, _, by) = found
        // Closed code: named itself, or approved for the library that brings it, and in that library's module or :app.
        val named = by == setOf(coordinate) && rows.any { it.verdict == "closed" && it.coordinate == coordinate }
        if (!named && !excused) return "$coordinate is closed code without an approval ($through)"
        val modules = rows.filter { it.verdict == "closed" && it.coordinate in by }.flatMap { it.modules }.distinct()
        return if (module == ":app" || module in modules) null
        else "$coordinate is closed code, allowed only in ${modules.joinToString()} and :app ($through)"
    }

    /** The ids of a POM's licences, or null when one of them is not in licenses.tsv. */
    fun licenseIds(found: List<String>): List<String>? =
        found.map { entry -> entry.split('|').firstNotNullOfOrNull { spdx[normal(it)] } ?: return null }

    private fun rejection(coordinate: String) = rows.firstOrNull { it.verdict == "reject" && fits(it.coordinate, coordinate) }
        ?.let { "$coordinate is rejected by the dependency table: ${it.why}" }

    private fun known(coordinate: String) = rows.filter { it.verdict != "reject" && it.coordinate == coordinate }

    /** Debug builds and tests may use what the app ships; a processor needs a row of its own. */
    private fun fitsScope(row: TableRow, scope: String) = when (scope) {
        "debug" -> row.scope in setOf("main", "debug")
        "test" -> row.scope in setOf("main", "debug", "test")
        else -> row.scope == scope
    }

    companion object {
        const val CLOSED = "closed"
        const val CLOSED_GROUP = "closed-group"

        fun lines(text: String) = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }

        private fun normal(name: String) = name.trim().lowercase().removePrefix("https://").removePrefix("http://").removeSuffix("/")

        internal fun fits(pattern: String, value: String) =
            Regex(pattern.split('*').joinToString(".*") { Regex.escape(it) }).matches(value)
    }
}
