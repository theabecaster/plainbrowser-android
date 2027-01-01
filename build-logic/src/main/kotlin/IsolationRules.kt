/** One row of `gradle/isolation.tsv`. */
private class IsolationRow(val tests: Boolean, val state: Regex, val files: List<String>, val what: String)

/**
 * The iPhone's `check-isolation.zsh` (docs/plan/01, 2.11): code of the app reaches a person's own state only in the files that send an
 * isolated run elsewhere, and a test starts Plain only through the helper that asks for isolation. A listed file of the app must name
 * `TestIsolation`; one that is gone must leave the list.
 */
class IsolationRules(table: String) {
    private val rows = DependencyRules.lines(table).map { line ->
        val cells = line.split('\t')
        require(cells.size == 4 && cells[0] in setOf("app", "tests")) { "isolation.tsv: app or tests, and 4 cells, expected in: $line" }
        IsolationRow(cells[0] == "tests", Regex(cells[1]), if (cells[2] == "-") emptyList() else cells[2].split(','), cells[3])
    }

    fun faults(path: String, text: String): List<String> {
        if (!path.endsWith(".kt") && !path.endsWith(".java")) return emptyList()
        val tests = path.substringBefore('/') in testModules
        if (!tests && testSet.containsMatchIn(path)) return emptyList()
        val code = withoutComments(text)
        return rows.filter { it.tests == tests }.flatMap { row ->
            val found = row.state.findAll(code).toList()
            when {
                found.isEmpty() -> emptyList()
                path !in row.files -> found.map { "$path:${code.substring(0, it.range.first).count { c -> c == '\n' } + 1}: ${it.value.trim()}: ${row.what} (gradle/isolation.tsv)" }
                !tests && "TestIsolation" !in code -> listOf("$path: gradle/isolation.tsv lists it for ${row.what}, and it never asks TestIsolation")
                else -> emptyList()
            }
        }
    }

    /** Listed files that are not there: a row left behind would excuse a new file of that name. */
    fun unused(paths: List<String>): List<String> = (rows.flatMap { it.files }.toSet() - paths.toSet()).map { "gradle/isolation.tsv names $it, which does not exist" }

    private companion object {
        val testModules = setOf("uitests", "benchmark", "baselineprofile")
        /** `testing/` and the test source sets reach no person's phone. */
        val testSet = Regex("""^testing/|/src/(test|androidTest)\w*/""")
    }
}

/** `*+` and `++` read a text in a loop. With `*` and `+` Java calls itself for every character, and a long text ends the lint with a StackOverflowError. */
private val comments = Regex("""("{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*+"|'(?:\\.|[^'\\\n])++')|//[^\n]*|/\*[\s\S]*?\*/""")

/** The code with its comments blanked and every line where it was. */
internal fun withoutComments(text: String) = comments.replace(text) { if (it.groupValues[1].isNotEmpty()) it.value else it.value.replace(Regex("[^\n]"), " ") }
