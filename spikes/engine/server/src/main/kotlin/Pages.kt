package com.plainbrowser.spike.server

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One saved answer. [cutAfter]: it promises [body] and sends only so many bytes. */
class Answer(
    val status: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray,
    val cutAfter: Int? = null,
    val delayMillis: Long = 0,
    val headMillis: Long = 0,
    val headBytes: Int = 0,
) {
    fun with(body: ByteArray) = Answer(status, headers, body, cutAfter, delayMillis, headMillis, headBytes)
}

class Request(val method: String, val target: String, val headers: List<Pair<String, String>>) {
    fun header(name: String) = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** Pages report here with a query that differs each time (iOS: TestServer.swift, `/place-note?`). */
    val isNote get() = target.startsWith("/place-note?")
}

/**
 * The pages of one or more folders, each with an index.json in the form of contract/test-pages/ (docs/development.md, "the overlay").
 * Our own pages may add `delay_ms`, the wait before the answer, `head`, the bytes that go ahead of a second wait, and a `method`: an
 * answer for that method alone. Without one an answer is for every method, as iOS's server has it.
 */
class Pages(folders: List<File>) {
    private class Saved(val folder: File, val whenAsked: String, val json: JsonObject)

    private val routes: Map<String, List<Saved>>

    init {
        val all = mutableMapOf<String, List<Saved>>()
        for (folder in folders) {
            val index = Json.parseToJsonElement(folder.resolve("index.json").readText()).jsonObject
            for (route in index.getValue("routes").jsonArray.map { it.jsonObject }) {
                val request = route.text("request")!!
                val answers = route.getValue("answers").jsonArray.map { Saved(folder, it.jsonObject.text("when") ?: "first", it.jsonObject) }
                require(all.put(request, answers) == null) { "$request is in two folders" }
            }
        }
        routes = all
    }

    val requests: Set<String> get() = routes.keys

    /** @param time how often this target was asked for, this time counted. Null: no such page. */
    fun answer(request: Request, time: Int, port: Int, token: String): Answer? {
        val all = routes[request.target] ?: return if (request.isNote) NOTED else null
        val saved = all.filter { it.json.text("method") == request.method }.ifEmpty { all.filter { "method" !in it.json } }
        fun kind(name: String) = saved.firstOrNull { it.whenAsked == name }
        val whole = kind("first") ?: return null
        val range = request.header("Range")
        if (range != null && saved.any { it.whenAsked.startsWith("range ") }) part(range, whole.read(port, token))?.let { return it }
        val isReload = request.header("Cache-Control")?.contains("no-cache") == true
        // As TestServer.swift tells them apart.
        val isDesktop = request.header("User-Agent")?.contains("Mobile") == false
        return (kind("reload").takeIf { isReload } ?: kind("desktop").takeIf { isDesktop } ?: kind("second").takeIf { time > 1 } ?: whole).read(port, token)
    }

    private fun part(range: String, whole: Answer): Answer? {
        val (from, to) = Regex("bytes=(\\d*)-(\\d*)").matchEntire(range)?.destructured ?: return null
        val last = whole.body.lastIndex
        val asked = when {
            from.isEmpty() && to.isEmpty() -> return null
            from.isEmpty() -> maxOf(0, whole.body.size - to.toInt())..last
            else -> from.toInt()..(to.toIntOrNull() ?: last).coerceAtMost(last)
        }
        if (asked.isEmpty()) return null
        val headers = whole.headers.toMutableList()
        headers.add(minOf(2, headers.size), "Content-Range" to "bytes ${asked.first}-${asked.last}/${whole.body.size}")
        return Answer("206 Partial Content", headers, whole.body.copyOfRange(asked.first, asked.last + 1))
    }

    private fun Saved.read(port: Int, token: String): Answer {
        val body = json["body"]?.jsonObject
        val cut = json["cut"]?.jsonObject
        fun filled(text: String) = text.replace("{{port}}", "$port").replace("{{token}}", token)
        val headers = json.getValue("headers").jsonArray.map { it.jsonObject }.map { it.text("name")!! to filled(it.text("value")!!) }
        val bytes = when {
            cut != null -> ByteArray(cut.getValue("promised").jsonPrimitive.int)
            body == null -> ByteArray(0)
            "file" in body -> folder.resolve(body.text("file")!!).readBytes()
            "byte" in body -> ByteArray(body.getValue("count").jsonPrimitive.int) { body.getValue("byte").jsonPrimitive.int.toByte() }
            else -> error("${folder.name}: a body in an unknown form: $body")
        }
        val isText = headers.any { (name, value) -> name == "Content-Type" && Regex("text/html|javascript|svg").containsMatchIn(value) }
        val head = json["head"]?.jsonObject
        return Answer(
            json.text("status")!!, headers, if (isText) filled(bytes.decodeToString()).encodeToByteArray() else bytes,
            cut?.getValue("sent")?.jsonPrimitive?.int, json["delay_ms"]?.jsonPrimitive?.long ?: 0,
            head?.getValue("then_ms")?.jsonPrimitive?.long ?: 0, head?.getValue("bytes")?.jsonPrimitive?.int ?: 0,
        )
    }

    private companion object {
        val NOTED = Answer("200 OK", listOf("Content-Type" to "text/html; charset=utf-8", "Cache-Control" to "no-store", "Connection" to "close"), ByteArray(0))
    }
}

private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull
