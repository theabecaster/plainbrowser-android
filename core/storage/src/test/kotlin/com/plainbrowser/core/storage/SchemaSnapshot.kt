package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import java.io.File

/** One line of `sqlite_master`. */
data class SchemaObject(val type: String, val name: String, val table: String, val sql: String?)

/** iOS's `SchemaSnapshot`: the schema as `sqlite_master` holds it, and the migrations in the order in which they were recorded. */
data class SchemaSnapshot(val objects: List<SchemaObject>, val migrations: List<String>) {
    /** What tells [actual] from this one, a line for each difference, with the table it belongs to. */
    fun differences(actual: SchemaSnapshot): List<String> {
        val (expected, found) = listOf(this, actual).map { snapshot -> snapshot.objects.associateBy { it.type to it.name } }
        val objects = (expected.keys + found.keys).mapNotNull { key ->
            val (wanted, there) = expected[key] to found[key]
            val what = "table ${(wanted ?: there)!!.table}: the ${key.first} ${key.second}"
            when {
                wanted == there -> null
                there == null -> "$what is missing"
                wanted == null -> "$what is not iOS's"
                else -> "$what differs\n  iOS:  ${wanted.sql}\n  here: ${there.sql}"
            }
        }
        return objects + listOfNotNull("the migrations differ\n  iOS:  $migrations\n  here: ${actual.migrations}".takeIf { migrations != actual.migrations })
    }

    /** Without what belongs to [tables], and without [migrations]. */
    fun without(tables: Set<String>, migrations: Set<String>) =
        SchemaSnapshot(objects.filter { it.table !in tables }, this.migrations.filter { it !in migrations })

    companion object {
        fun read(db: Database) = SchemaSnapshot(
            db.fetchAll("SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name") {
                SchemaObject(it.text(0)!!, it.text(1)!!, it.text(2)!!, it.text(3))
            },
            db.texts("SELECT identifier FROM grdb_migrations ORDER BY rowid"),
        )

        /** iOS's own file, `contract/storage/schema.json`. */
        fun ofIOS(): SchemaSnapshot {
            val root = Json(File(System.getProperty("plain.schema")).readText()).read() as Map<*, *>
            fun texts(list: Any?) = (list as List<*>).map { it as String? }
            return SchemaSnapshot(
                (root["objects"] as List<*>).map { row -> texts(row).let { SchemaObject(it[0]!!, it[1]!!, it[2]!!, it[3]) } },
                texts(root["migrations"]).map { it!! },
            )
        }
    }
}

/** As much of JSON as that file has: objects, lists, texts and null. */
private class Json(private val text: String) {
    private var at = 0

    private fun next(): Char {
        while (text[at].isWhitespace()) at++
        return text[at]
    }

    private fun expect(character: Char) {
        check(next() == character) { "no $character at $at" }
        at++
    }

    fun read(): Any? = when (next()) {
        '{' -> buildMap { all('}') { string().also { expect(':') }.let { put(it, read()) } } }
        '[' -> buildList { all(']') { add(read()) } }
        '"' -> string()
        else -> null.also {
            check(text.startsWith("null", at)) { "neither a text nor null at $at" }
            at += 4
        }
    }

    private fun all(end: Char, part: () -> Unit) {
        at++
        while (next() != end) {
            part()
            if (next() == ',') at++
        }
        at++
    }

    private fun string(): String = buildString {
        expect('"')
        while (text[at] != '"') {
            val character = text[at++]
            if (character != '\\') {
                append(character)
                continue
            }
            when (val escaped = text[at++]) {
                'n' -> append('\n')
                't' -> append('\t')
                '"', '\\', '/' -> append(escaped)
                'u' -> append(text.substring(at, at + 4).toInt(16).toChar()).also { at += 4 }
                else -> error("an escape that is not known: $escaped")
            }
        }
        at++
    }
}
