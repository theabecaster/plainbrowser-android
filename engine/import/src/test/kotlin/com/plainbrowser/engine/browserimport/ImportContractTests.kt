package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.storage.ImportedReadingItem
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable

/** The same made files as on the iPhone, and the same answers. */
class ImportContractTests {
    private val vector = Json.parseToJsonElement(File(System.getProperty("plain.importVector")).readText()).jsonObject

    private fun JsonObject.text(name: String): String? = getValue(name).jsonPrimitive.contentOrNull
    private fun list(vararg values: Any?): JsonElement = JsonArray(
        values.map {
            when (it) {
                null -> JsonNull
                is JsonElement -> it
                is String -> JsonPrimitive(it)
                is Long -> JsonPrimitive(it)
                is Boolean -> JsonPrimitive(it)
                else -> error("no such value")
            }
        },
    )

    private fun all(values: List<JsonElement>) = JsonArray(values)

    @OptIn(ExperimentalStdlibApi::class)
    private fun bytes(file: JsonObject): ByteArray = file["text"]?.jsonPrimitive?.content?.toByteArray() ?: file.text("hex")!!.hexToByteArray()

    private fun file(file: JsonObject) = picked(file.text("name"), bytes(file))

    private fun answer(files: List<ImportFile>): JsonElement = try {
        val contents = read(*files.toTypedArray())
        JsonObject(
            mapOf(
                "favorites" to all(contents.favorites.map { list(it.url, it.title) }),
                "reading_list" to all(contents.readingList.map { item: ImportedReadingItem -> list(item.url, item.title, micros(item.addedAt)) }),
                "history" to all(
                    contents.historySources.map { source ->
                        JsonObject(mapOf("name" to JsonPrimitive(source.name), "pages" to all(source.pages.map { list(it.url, it.title, micros(it.date), it.count) })))
                    },
                ),
            ),
        )
    } catch (refused: ImportException) {
        JsonObject(mapOf("refused" to JsonPrimitive(refused.failure.name.replaceFirstChar { it.lowercase() })))
    }

    @Test fun everyFileIsReadAsOnTheIPhone() {
        val cases = vector.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(192, cases.size)
        assertAll(
            cases.map { case ->
                Executable { assertEquals(case["read"], answer(case.getValue("files").jsonArray.map { file(it.jsonObject) }), case.text("case")) }
            },
        )
    }

    @Test fun brokenTagsAreReadAsOnTheIPhone() {
        val files = vector.getValue("bookmark_files").jsonArray.map { it.jsonObject }
        assertEquals(901, files.size)
        assertAll(
            files.map { file ->
                Executable {
                    val bytes = bytes(file)
                    val links = inFolder { folder ->
                        val copy = File(folder, "0").also { it.writeBytes(bytes) }
                        Bytes(copy).use { NetscapeBookmarks(it, now, Kept()).links() }
                    }
                    assertEquals(file["links"], all(links.map { list(it.url, it.title, it.added?.let(::micros), it.inToolbar, it.inReadingList) }), String(bytes))
                }
            },
        )
    }

    @Test fun theHistoryNobodyPickedIsTheSame() {
        val cases = vector.getValue("default_sources").jsonArray.map { it.jsonObject }
        assertEquals(20, cases.size)
        for (case in cases) {
            val sources = case.getValue("names").jsonArray.mapIndexed { index, name -> HistorySource(index, name.jsonPrimitive.contentOrNull, emptyList()) }
            val source = case.getValue("source").let { if (it is JsonNull) null else it.jsonPrimitive.int }
            assertEquals(source, ImportContents(historySources = sources).defaultHistorySource(case.text("profile")), case.toString())
        }
    }
}
