package com.plainbrowser.core.shared

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** `contract/vectors/browser/plain-links.json`: what the pinned iPhone code writes for each command and reads from each link. */
class ContractPlainLinksTests {
    private val links = plainLink()

    @Test fun everyLinkIsWrittenAndReadAsOnTheIPhone() {
        val (written, read) = compare(file())
        assertEquals(12 to 51, written to read)
    }

    /** The reader itself: whatever is wrong in a case, it is noticed. */
    @Test fun aWrongCaseIsNoticed() {
        val file = file()
        val wrongs = wrong(file)
        for ((what, wrong) in wrongs) assertThrows(Throwable::class.java, { compare(wrong) }, what)
        println("COST contract.wrongPlainLinks wrong=${wrongs.size}")
    }

    /** A file that is not there fails. */
    private fun file(): Map<String, Any?> {
        val folder = System.getenv("CONTRACT_VECTORS") ?: "../../contract/vectors"
        val file = File(folder, "browser/plain-links.json")
        check(file.exists()) { "${file.absolutePath} is not there" }
        return fields(StrictJson(file.readText()).read())
    }

    /** Compares every case and returns how many were written and read. */
    private fun compare(file: Map<String, Any?>): Pair<Int, Int> {
        members(file, "_note", "written", "read")
        assertTrue(file["_note"] is String)
        val written = file["written"] as List<*>
        for (case in written.map(::fields)) {
            members(case, "command", "link", "reads_back")
            val link = case["link"] as String
            assertEquals(link, links.link(command(case["command"])!!))
            assertEquals(command(case["reads_back"]), links.command(link), link)
        }
        val read = file["read"] as List<*>
        for (case in read.map(::fields)) {
            val link = case["link"] as String
            if (case["is_url"] as Boolean) {
                members(case, "link", "is_url", "command")
                assertEquals(command(case["command"]), links.command(link), link)
            } else {
                members(case, "link", "is_url")
                assertEquals(null, links.command(link), link)
            }
        }
        return written.size to read.size
    }

    private fun command(value: Any?): PlainCommand? {
        val given = fields(value ?: return null)
        fun text(name: String) = given[name] as String
        val names = HashSet<String>()
        val command = when (val what = text("do")) {
            "focus_search" -> PlainCommand.FocusSearch
            "search" -> PlainCommand.Search(text("words")).also { names += "words" }
            "open" -> PlainCommand.Open(text("url"), origin(text("from"))).also { names += listOf("url", "from") }
            "new_tab" -> PlainCommand.NewTab
            "new_private_tab" -> PlainCommand.NewPrivateTab
            "show_tabs" -> PlainCommand.ShowTabs
            "open_chat" -> PlainCommand.OpenChat(text("conversation"), given["message"] as String?, given["account_tag"] as String?)
                .also { names += listOf("conversation", "message", "account_tag") }
            "open_messages" -> PlainCommand.OpenMessages
            else -> error("an unknown command: $what")
        }
        members(given, "do", *names.toTypedArray())
        return command
    }

    private fun origin(name: String) = when (name) {
        "other_app" -> LinkOrigin.OtherApp
        "system" -> LinkOrigin.System
        else -> error("an unknown origin: $name")
    }

    private fun members(given: Map<String, Any?>, vararg names: String) = check(given.keys == names.toSet()) { "members ${given.keys}, not ${names.toSet()}" }

    @Suppress("UNCHECKED_CAST")
    private fun fields(value: Any?) = value as Map<String, Any?>

    /** [value] with one thing wrong, in every way: a member missing, one too many, and each value another one. The note may say anything. */
    private fun wrong(value: Any?): List<Pair<String, Map<String, Any?>>> = wrongValues(value).map { (what, wrong) -> what to fields(wrong) }

    private fun wrongValues(value: Any?): List<Pair<String, Any?>> = when (value) {
        null -> listOf("null" to mapOf("do" to "focus_search"))
        is Boolean -> listOf("not $value" to !value)
        is String -> listOf("$value+" to "$value+", "no $value" to null)
        is List<*> -> value.indices.flatMap { at ->
            wrongValues(value[at]).map { (what, wrong) -> "$at $what" to value.toMutableList<Any?>().apply { set(at, wrong) } }
        }
        is Map<*, *> -> value.keys.flatMap { key ->
            // Another link that is read may well have the same answer.
            val any = key == "_note" || key == "link" && "is_url" in value
            val others = if (any) emptyList() else wrongValues(value[key]).map { (what, wrong) -> "$key $what" to value + (key to wrong) }
            others + ("no $key" to value - key)
        } + ("a member more" to value + ("more" to null))
        else -> error("no value is a $value")
    }
}
