package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The rules the pinned iPhone code wrote down in `contract/vectors/browser/` (docs/development.md, "Files that hold rules as text"): this
 * app's answers are printed in the same words and compared as text.
 */
class ContractRulesTests {
    @Test fun tabRules() {
        val scripts = scripts()
        // The first difference of each script: what comes after it in the same script may only follow from it.
        val differences = scripts.mapNotNull { (name, steps) ->
            val runner = ScriptRunner()
            steps.withIndex().firstNotNullOfOrNull { (at, step) ->
                runCatching { runner.run(step) }.exceptionOrNull()
                    ?.let { "$name, step ${at + 1}: ${step - "after" - "sent" - "answers"}\n${it.message ?: it}" }
            }
        }
        expect(differences.isEmpty(), "${differences.size} scripts differ:\n" + differences.joinToString("\n\n"))
        println("COST contract.tabRules scripts=${scripts.size} steps=${scripts.values.sumOf { it.size }}")
    }

    /** The reader itself: whatever is wrong in a step of any kind, it is noticed there. */
    @Test fun aWrongTabRuleIsNoticed() {
        val scripts = scripts()
        val kinds = scripts.values.flatten().map { it["do"] as String }.toSet()
        var wrongs = 0
        val missed = ArrayList<String>()
        for (kind in kinds) {
            // The earliest step of the kind, the earliest that sends something and the earliest with an answer.
            val all = scripts.values.flatMap { steps -> steps.indices.filter { steps[it]["do"] == kind }.map { steps to it } }.sortedBy { it.second }
            val chosen = listOfNotNull(
                all.first(), all.firstOrNull { (steps, at) -> (steps[at]["sent"] as List<*>).isNotEmpty() },
                all.firstOrNull { (steps, at) -> steps[at]["answer"] != null },
            )
            for ((steps, at) in chosen.distinct()) {
                for ((what, step) in wrongSteps(steps[at])) {
                    val runner = ScriptRunner()
                    for (before in steps.take(at)) runner.run(before)
                    wrongs++
                    if (runCatching { runner.run(step) }.isSuccess) missed += "$kind: $what"
                }
            }
        }
        assertEquals(emptyList<String>(), missed)
        println("COST contract.wrongTabRules kinds=${kinds.size} wrong=$wrongs")
    }

    /** [step] with one thing wrong, in every way: each member missing, one too many, another call, and each text of the results changed. */
    private fun wrongSteps(step: Map<String, Any?>): List<Pair<String, Map<String, Any?>>> {
        val wrong = ArrayList<Pair<String, Map<String, Any?>>>()
        for (member in step.keys) wrong += "no $member" to step - member
        wrong += "a member more" to step + ("more" to null)
        wrong += "an unknown call" to step + ("do" to "nothing known")
        for (member in listOf("answer", "answers", "sent", "after")) {
            if (member in step) for (value in wrongValues(step[member])) wrong += "$member $value" to step + (member to value)
        }
        return wrong
    }

    private fun wrongValues(value: Any?): List<Any?> = when (value) {
        null -> listOf("null", "-", "[]")
        is String -> listOf("$value ", null)
        is List<*> -> value.indices.flatMap { at ->
            wrongValues(value[at]).map { value.toMutableList<Any?>().apply { set(at, it) } } + listOf(value.filterIndexed { i, _ -> i != at })
        } + listOf(value + "flush")
        is Map<*, *> -> value.keys.flatMap { key -> wrongValues(value[key]).map { value + (key to it) } + listOf(value - key) } +
            listOf(value + ("more" to null))
        else -> error("no result is a $value")
    }

    /** The steps of each script by its name. */
    private fun scripts(): Map<String, List<Map<String, Any?>>> {
        val file = Given(contractFile("tab-rules.json"))
        file.text("_note")
        val scripts = Given.finished(file, file.each("scripts") { 
            val name = it.text("name")
            name to (it.any("steps") as List<*>).map(::fields).map { step -> if (name == PRIVATE_IN_SAVED_STACK) withoutPrivateClosed(step) else step }
        })
        expect(scripts.isNotEmpty() && scripts.all { it.second.isNotEmpty() })
        return scripts.toMap().also { assertEquals(scripts.size, it.size, "two scripts have one name") }
    }

    /**
     * The one place where this app reads a made-up session in its own way (docs/decisions.md, "A private tab in the saved closed list is not taken in"):
     * the private tabs `x8` and `x9` of the saved closed list are not read. So the batch `old1`, which has only `x8`, is not there, and `x9` is in no list and no count. Everything else of the script stays as it is.
     */
    private fun withoutPrivateClosed(step: Map<String, Any?>): Map<String, Any?> {
        val isOpen = (step["after"] as List<*>).any { (it as String).startsWith("tab x9:") }
        fun oneLess(line: String, count: String) = line.replace(Regex("(?<=$count )\\d+")) { "${it.value.toInt() - 1}" }
        fun without(line: String): String? {
            if (listOf("tab x9:", "closed tab x8:", "closed tab x9:", "closed old1 ").any(line::startsWith)) return null
            val isListed = line.startsWith("in ") && Regex("tabs \\[[^]]*\\bx9\\b").containsMatchIn(line)
            val rest = line.replace("; x9 in w1 place 1 after - pane -", "").replace(" x9", "").replace("last closed old1", "last closed -")
                .replace(Regex("\\[(old1|x9) ?"), "[")
            return if (isListed) oneLess(rest, "tabs of the user") else if (isOpen) oneLess(rest, "tabs held") else rest
        }
        fun without(value: Any?): Any? = when (value) {
            is String -> without(value)
            is List<*> -> value.mapNotNull(::without)
            is Map<*, *> -> value.mapValues { without(it.value) }
            else -> value
        }
        return step.mapValues { (name, value) -> if (name in listOf("answer", "answers", "sent", "after")) without(value) else value }
    }

    @Test fun openingAndReturn() {
        val rules = contractFile("launch-rules.json")
        val left = Instant.fromEpochSeconds(1_778_307_200)
        val hint = LaunchHint(newID(), newID(), url = "https://example.com/", leftAt = left)
        compareContract(rules.list("opening"), "opens") { case ->
            val away = case["away"]?.toString()?.toDouble()?.seconds
            (if (away == null) LaunchRules.opening(null, left) else LaunchRules.opening(hint, left + away)).label
        }
        compareContract(rules.list("on_return"), "opens") { case ->
            LaunchRules.onReturn(left, left + case["away"].toString().toDouble().seconds, case.on("shows_page"), case.on("is_occupied"))?.label
        }
    }

    @Test fun holds() {
        val cases = need(contractFile("launch-rules.json")["hold"] as Map<*, *>?)
        expect(cases.isNotEmpty())
        val wrong = cases.mapNotNull { (state, theirs) ->
            val given = state.toString().split(" ").associate { it.substringBefore("=") to it.substringAfter("=", "") }
            fun time(name: String) = given[name]?.toDouble()?.seconds
            val s = LaunchHoldRules.State(
                held = need(time("held")), restoredFor = time("restored_for"), hasBegun = "has_begun" in given, isLoading = "is_loading" in given,
                hasPainted = "has_painted" in given, failed = "failed" in given, stopped = "stopped" in given, askedFor = time("asked_for"),
                loadEndedFor = time("load_ended_for"),
            )
            val step = when (val step = LaunchHoldRules.step(s)) {
                LaunchHoldRules.Step.Hold -> "hold"
                LaunchHoldRules.Step.StartLoad -> "start load"
                is LaunchHoldRules.Step.Drop -> "drop ${step.reason.label}"
            }
            val mine = step + if (LaunchHoldRules.isEased(s)) ", eased" else ""
            if (mine == theirs) null else "$state: $theirs, here $mine"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun savesAndNewTabs() {
        val rules = contractFile("launch-rules.json")
        compareContract(rules.list("save"), "remembers") { case ->
            LaunchSaveRules.choose(case.on("shows"), case.on("painted"), case.on("hold_up"), case.on("same_as_remembered"))
                .name.replaceFirstChar { it.lowercase() }
        }
        compareContract(rules.list("new_tab"), "does") { case ->
            when (NewTabRule.newTab(case.on("private"), case["fallback_on_screen_is_private"] as Boolean?)) {
                NewTabRule.TakeFallback -> "take fallback"
                NewTabRule.AddTab -> "add tab"
                NewTabRule.AddTabAndDropFallback -> "add tab, drop fallback"
            }
        }
    }
}

private const val PRIVATE_IN_SAVED_STACK = "a saved session that holds private tabs"
