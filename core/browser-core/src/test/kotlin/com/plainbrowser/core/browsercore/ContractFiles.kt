package com.plainbrowser.core.browsercore

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals

// Reading the files of `contract/vectors/`.

/** A file that is not there fails: a rule that nobody compares is not known to be the iPhone's. */
fun contractFile(name: String): Map<String, Any?> = contractFile("browser", name)

/** A file of an earlier pin (`parity/held/held.tsv`): our code follows the newer one in a step of its own. */
fun heldContractFile(name: String): Map<String, Any?> = contractFile("browser", name, "../../parity/held/vectors")

fun contractFile(part: String, name: String, folder: String = System.getenv("CONTRACT_VECTORS") ?: "../../contract/vectors"): Map<String, Any?> {
    val file = File(folder, "$part/$name")
    check(file.exists()) { "${file.absolutePath} is not there" }
    return fields(JsonText(file.readText()).read())
}

/** One answer of a list of calls. A number is compared as text. */
fun compareContract(cases: List<Map<String, Any?>>, member: String, answer: (Map<String, Any?>) -> Any?) {
    expect(cases.isNotEmpty())
    for (case in cases) {
        val theirs = case.getValue(member)
        assertEquals(if (theirs is JsonNumber) theirs.whole.toString() else theirs, answer(case), "$member: ${case - member}")
    }
}

@Suppress("UNCHECKED_CAST")
fun fields(value: Any?) = value as Map<String, Any?>
fun Map<String, Any?>.list(name: String) = (getValue(name) as List<*>).map(::fields)
fun Map<String, Any?>.texts(name: String) = (getValue(name) as List<*>).map { it.toString() }
fun Map<String, Any?>.on(name: String) = getValue(name) as Boolean
fun Map<String, Any?>.text(name: String) = getValue(name) as String?
fun Map<String, Any?>.number(name: String) = (getValue(name) as JsonNumber?)?.let { Math.toIntExact(need(it.whole)) }
