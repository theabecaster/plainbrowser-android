package com.plainbrowser.engine.web

import java.util.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormAnswersTests {
    private val waits = ArrayDeque<() -> Unit>()
    private val answers = FormAnswers<Any> { waits += it }

    /** The short time after the oldest form that is still fresh is over. */
    private fun timePasses() = waits.removeFirst()()

    @Test fun theAnswerToAFormIsOneWhicheverWordComesFirst() {
        answers.started("n1", "https://a/send#form")
        answers.requested("https://a/send", isForm = true)
        assertFalse(answers.ended("n0"))
        assertTrue(answers.ended("n1"))
        assertFalse(answers.ended("n1"), "it has been said")
        timePasses()
        answers.requested("https://a/send#form", isForm = true)
        answers.started("n2", "https://a/send")
        assertTrue(answers.ended("n2"))
    }

    @Test fun aFormIsOneHoweverLongItTakes() {
        answers.requested("https://a/send", isForm = true)
        answers.started("n1", "https://a/send")
        timePasses()
        assertTrue(answers.ended("n1"))
    }

    @Test fun afterAShortTimeALinkToItsAddressIsAPage() {
        answers.requested("https://a/send", isForm = true)
        answers.requested("https://a/send", isForm = true)
        for (isForm in listOf(true, true, false)) {
            answers.started("link", "https://a/send")
            assertEquals(isForm, answers.ended("link"))
            if (isForm) timePasses()
        }
    }

    @Test fun nothingIsLeftAfterManyForms() {
        val marks = List(201) { Any() }
        for (number in 1..200) {
            answers.requested("https://a/$number", isForm = true)
            answers.requested("https://a/send", isForm = true)
            if (number % 2 == 0) answers.started(marks[number], "https://a/$number")
            if (number % 4 == 0) answers.ended(marks[number])
        }
        while (waits.isNotEmpty()) timePasses()
        for (number in 2..200 step 4) answers.ended(marks[number])
        for (name in listOf("underWay", "fresh")) assertEquals(0, (FormAnswers::class.java.getDeclaredField(name).apply { isAccessible = true }.get(answers) as Collection<*>).size, name)
    }

    /** A form goes to /send, and the server sends its load on to /done. Of a form that goes there as one, the engine only says which load it is. */
    private fun sendsOn(between: () -> Unit = {}, asForm: Boolean = false, to: String = "https://a/done", form: String = "form"): Boolean {
        answers.requested("https://a/send", isForm = true)
        answers.started(form, "https://a/send")
        if (!asForm) answers.leadsOn("https://a/done#top", byAddress = true)
        between()
        answers.sentOn(form, to)
        return answers.ended(form)
    }

    @Test fun thePageAFormWasSentOnToIsNone() {
        assertFalse(sendsOn())
        assertTrue(sendsOn(asForm = true), "307")
        assertTrue(sendsOn(asForm = true, between = { answers.leadsOn("https://a/done", byAddress = false) }))
        assertTrue(sendsOn(to = "https://a/other"), "that was another load's word")
        assertTrue(sendsOn(between = { answers.leadsOn("https://a/other", byAddress = true) }))
    }

    /** What is told of where a load leads is for the next word alone, whichever load that one is of. */
    @Test fun aRedirectIsNeverTakenForAnotherLoads() {
        for ((what, between) in listOf<Pair<String, () -> Unit>>(
            "another load is told to be sent on" to { answers.sentOn("other", "https://a/done") },
            "to somewhere else" to { answers.sentOn("other", "https://a/else") },
            "another begins and ends" to { answers.started("other", "https://a/x"); answers.ended("other") },
            "one ends that nobody has told of" to { answers.ended("other") },
            "two are under way" to { answers.started("other", "https://a/x"); answers.leadsOn("https://a/done", byAddress = true) },
        )) {
            assertTrue(sendsOn(between), what)
            answers.ended("other")
        }
        // The word that names the load never comes, and a form is sent on to the same address as one.
        answers.leadsOn("https://a/done", byAddress = true)
        assertTrue(sendsOn(asForm = true), "a begin came between")
        val isForm = sendsOn(asForm = true, between = {
            answers.started("off", "https://a/old")
            answers.leadsOn("https://a/done", byAddress = true)
            answers.ended("off")
        })
        assertTrue(isForm, "an end came between")
    }

    @Test fun aPageThatComesBackIsWhatItsListSays() = assertEquals(listOf(false, true), says("B1 R2 E1 B2 E2", "back", "post"))

    /** Each has gone wrong by another rule. Two words for a load: its own, and that it was called off. */
    @Test fun noOrderHidesAForm() {
        for ((order, loads) in listOf(
            // Called off, with a request that comes late or never.
            "B1 E1 R1 B2 R2 E2" to "back,post", "B1 E1 R1 B2 R2 B3 E2 R3 E3" to "off,post,get", "B1 B2 R2 E1 R3 E2 B3 E3" to "off,post,get",
            // Three others begin and end between the request of a form and its begin.
            "R4 B1 E1 B2 E2 B3 E3 B4 E4" to "back,back,back,post",
            // The later one ends first.
            "B1 R1 B2 R2 E2 E1 B3 R3 E3 B4 R4 E4 B5 R5 E5" to "get,get,post,get,post",
            "R1 R2 B1 E1 B2 E2" to "post,get", "B1 R1 R2 E1 B2 E2" to "post,get",
        )) {
            val kinds = loads.split(',')
            val said = says(order, *kinds.toTypedArray())
            kinds.forEachIndexed { load, kind -> if (kind == "post") assertTrue(said[load], "$order, load ${load + 1}") }
        }
        // A form that was called off, and its late request.
        assertEquals(listOf(false, true), says("B1 E1 R1 B2 R2 E2", "post", "get"), "a link there counts as well for a short time")
    }

    /** What is said of each load at its end, all at one address. B begins, R is asked for, E ends. */
    private fun says(order: String, vararg loads: String): List<Boolean> {
        val answers = FormAnswers<Any> { }
        val marks = loads.map { Any() }
        val said = BooleanArray(loads.size)
        for (word in order.split(' ')) {
            val load = word.drop(1).toInt() - 1
            when (word[0]) {
                'B' -> answers.started(marks[load], "https://a/send", isReturn = loads[load] == "back")
                'R' -> answers.requested("https://a/send", isForm = loads[load] == "post")
                else -> said[load] = answers.ended(marks[load])
            }
        }
        return said.toList()
    }

    // --- What people do ---

    /** One load after the other, the request of each before its begin or after it. Returns what the last page is. [isSlow]: a while lies between them. */
    private fun isFormAfter(isSlow: Boolean, vararg loads: Triple<String, Boolean, Boolean>): Set<Boolean> = choices(listOf(true, false), loads.size).map { firsts ->
        val waits = ArrayList<() -> Unit>()
        val answers = FormAnswers<Any> { waits += it }
        loads.mapIndexed { place, (address, isForm, isSentOn) ->
            val navigation = Any()
            if (firsts[place]) answers.requested(address, isForm)
            answers.started(navigation, address)
            if (!firsts[place]) answers.requested(address, isForm)
            if (isSentOn) answers.leadsOn("https://a/home", byAddress = true)
            if (isSentOn) answers.sentOn(navigation, "https://a/home")
            answers.ended(navigation).also {
                if (isSlow) waits.forEach { it() }
                if (isSlow) waits.clear()
            }
        }.last()
    }.toSet()

    private fun form(address: String, isSentOn: Boolean = false) = Triple(address, true, isSentOn)
    private fun page(address: String) = Triple(address, false, false)

    /** Of a load that was stopped, that came to nothing (204) or became a download, the engine says the same words: it begins and it ends. */
    @Test fun everydayPagesAreOrdinaryOnes() {
        val ordinary = mapOf(
            "sign in, and sent on to a page (302, 303)" to arrayOf(page("https://a/login"), form("https://a/login", isSentOn = true)),
            "and then a link" to arrayOf(form("https://a/login", isSentOn = true), page("https://a/home")),
            "a link elsewhere" to arrayOf(form("https://a/send"), page("https://a/other")),
            "a search" to arrayOf(page("https://a/search"), page("https://a/search?q=heron")),
        )
        // To an address that a form was sent to a moment ago it counts as one.
        val afterAWhile = mapOf(
            "sent back to the form's own address, and a link to it" to arrayOf(form("https://a/form", isSentOn = true), page("https://a/form")),
            "a link to the address of an answer, or one that was stopped, came to nothing or became a download" to arrayOf(form("https://a/send"), page("https://a/send")),
            "the same after two of them" to arrayOf(form("https://a/send"), form("https://a/send"), page("https://a/send")),
            "the answer, a link to it, and that page loaded again" to arrayOf(form("https://a/send"), page("https://a/send"), page("https://a/send")),
        )
        for (isSlow in listOf(true, false)) for ((what, loads) in ordinary) assertEquals(setOf(false), isFormAfter(isSlow, *loads), what)
        for (isSlow in listOf(true, false)) for ((what, loads) in afterAWhile) assertEquals(setOf(!isSlow), isFormAfter(isSlow, *loads), what)
        for (isSlow in listOf(true, false)) for (before in listOf(page("https://a/send"), form("https://a/send"))) assertEquals(setOf(true), isFormAfter(isSlow, before, form("https://a/send")))
    }

    // --- All orders ---

    /**
     * All that are sent on lead to one address.
     * @property leads the server says where to, for a page that is asked for by its address
     * @property isNamed the engine says which load was sent on. Without [leads]: a form that is sent on as a form
     * @property isOff it was called off: its request and the word of where it leads come at any time, or never
     */
    private enum class Load(val isForm: Boolean = false, val leads: Boolean = false, val isNamed: Boolean = false, val asks: Boolean = true, val isReturn: Boolean = false, val isOff: Boolean = false) {
        Page, PageSentOn(leads = true, isNamed = true), Form(isForm = true), FormSentOn(isForm = true, leads = true, isNamed = true), FormKept(isForm = true, isNamed = true),
        Back(asks = false, isReturn = true), FormOff(isForm = true, isOff = true), NeverAsked(asks = false, isOff = true),
        OffSentOn(leads = true, isNamed = true, isOff = true), OffNeverNamed(leads = true, isOff = true);

        val isSentOn get() = leads || isNamed
        val words get() = Word.entries.filter {
            when (it) {
                Word.Begin, Word.End -> true
                Word.Request -> asks
                Word.LeadsOn -> leads
                Word.SentOn -> isNamed
                Word.TimeOver -> isForm
            }
        }
    }

    private enum class Word { Begin, Request, LeadsOn, SentOn, End, TimeOver }
    private class Said(val word: Word, val load: Int)

    /**
     * Loads begin in their order. All else holds within one load: its page was asked for before its end, and it begins before the short time after its request is over.
     * Where it leads may be told before its begin, and after its end if it was called off.
     */
    private fun mustPrecede(a: Said, b: Said, loads: List<Load>): Boolean {
        if (a.load != b.load) return a.load < b.load && a.word == Word.Begin && b.word == Word.Begin
        val isOff = loads[a.load].isOff
        return when (a.word) {
            Word.Begin -> b.word == Word.End || b.word == Word.TimeOver
            Word.Request -> b.word == Word.LeadsOn || b.word == Word.SentOn || b.word == Word.TimeOver || b.word == Word.End && !isOff
            Word.LeadsOn -> b.word == Word.SentOn || b.word == Word.End && !isOff
            Word.SentOn -> b.word == Word.End && !isOff
            else -> false
        }
    }

    private fun words(loads: List<Load>) = loads.flatMapIndexed { place, load -> load.words.map { Said(it, place) } }

    private fun eachOrder(loads: List<Load>, act: (List<Said>) -> Unit) {
        val done = ArrayList<Said>()
        fun rest(left: List<Said>) {
            if (left.isEmpty()) return act(done)
            for (one in left) if (left.none { it !== one && mustPrecede(it, one, loads) }) {
                done += one
                rest(left - one)
                done.removeAt(done.lastIndex)
            }
        }
        rest(words(loads))
    }

    private fun <A> choices(from: List<A>, many: Int): List<List<A>> = if (many == 0) listOf(emptyList()) else choices(from, many - 1).flatMap { some -> from.map { some + it } }

    /** The first address is the same for all: another name for it changes nothing. */
    private fun addresses(many: Int) = choices(listOf("x", "y"), many - 1).map { listOf("x") + it }

    private var forms = 0
    private var others = 0

    private fun look(loads: List<Load>, at: List<String>, order: List<Said>) {
        val waits = HashMap<Int, () -> Unit>()
        var asking = -1
        val answers = FormAnswers<Any> { waits[asking] = it }
        val marks = loads.map { Any() }
        for ((now, said) in order.withIndex()) {
            val load = loads[said.load]
            when (said.word) {
                Word.Begin -> answers.started(marks[said.load], at[said.load], load.isReturn)
                Word.Request -> { asking = said.load; answers.requested(at[said.load], load.isForm) }
                Word.LeadsOn -> answers.leadsOn("on", byAddress = true)
                Word.SentOn -> answers.sentOn(marks[said.load], "on")
                Word.TimeOver -> waits.getValue(said.load)()
                Word.End -> {
                    val isForm = answers.ended(marks[said.load])
                    fun whenIs(word: Word, of: Int) = order.indexOfFirst { it.word == word && it.load == of }
                    val begin = whenIs(Word.Begin, said.load)
                    val isSent = loads.indices.any { other ->
                        val asked = whenIs(Word.Request, other)
                        loads[other].isForm && at[other] == at[said.load] && asked in 0 until now && (asked > begin || whenIs(Word.TimeOver, other) > begin)
                    }
                    fun isUnderWay(other: Int, then: Int) = whenIs(Word.Begin, other) < then && whenIs(Word.End, other) > then
                    // The load whose word of where it leads was taken for this one's: the last word before that could use it up, while this load ran alone.
                    val named = whenIs(Word.SentOn, said.load)
                    val leader = if (named !in begin until now || loads.indices.any { it != said.load && isUnderWay(it, named) }) null
                        else order.subList(0, named).lastOrNull { it.word != Word.Request && it.word != Word.TimeOver }?.takeIf { it.word == Word.LeadsOn }?.load
                    fun text() = order.joinToString(" ") { "${it.word}${it.load + 1}" } + " of $loads at $at"
                    assertEquals(isSent && !load.isReturn && leader == null, isForm) { "load ${said.load + 1} in ${text()}" }
                    // The known limit: a load that nobody has told of, or that is over, leads to the very address to which this form is sent on as one.
                    if (load.isForm && !load.leads && !load.isOff && !isForm) {
                        val other = checkNotNull(leader) { "a form is missed: ${text()}" }
                        assertTrue(load == Load.FormKept && other != said.load && !isUnderWay(other, order.indexOfFirst { it.word == Word.LeadsOn && it.load == other })) { "a form is missed: ${text()}" }
                        limits++
                    }
                    if (isForm) forms++ else others++
                }
            }
        }
    }

    private var limits = 0

    private fun someOrders(loads: List<Load>, many: Int, some: Random, act: (List<Said>) -> Unit) = repeat(many) {
        val left = words(loads).toMutableList()
        val order = ArrayList<Said>()
        while (left.isNotEmpty()) {
            val free = left.filter { one -> left.none { it !== one && mustPrecede(it, one, loads) } }
            order += free[some.nextInt(free.size)].also { left -= it }
        }
        act(order)
    }

    /** All orders, and a share of those with two redirects: there are too many. */
    @Test fun noFormIsMissedInAnyOrderOfTwoLoads() {
        val some = Random(7)
        for (loads in choices(Load.entries, 2)) {
            val each = { order: List<Said> -> for (at in addresses(2)) look(loads, at, order) }
            if (loads.all { it.isSentOn }) someOrders(loads, 5000, some, each) else eachOrder(loads, each)
        }
        assertTrue(forms > 1000 && others > 1000 && limits > 0, "$forms $others $limits")
    }

    /** All orders without a redirect, and a share of those with one. */
    @Test fun noFormIsMissedInOrdersOfThreeLoads() {
        val some = Random(7)
        for (loads in choices(Load.entries, 3)) {
            val each = { order: List<Said> -> for (at in addresses(3)) look(loads, at, order) }
            if (loads.any { it.isSentOn }) someOrders(loads, 300, some, each) else eachOrder(loads, each)
        }
        assertTrue(forms > 1000 && others > 1000, "$forms $others")
    }
}
