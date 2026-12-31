package com.plainbrowser.ui.designsystem

import java.io.File

/** contract/generated/motion.json: what the pinned Swift answered (tools/parity/motion.py). No JSON library: the form is that script's own. */
internal object MotionFile {
    private val text = File("../../contract/generated/motion.json").readText()

    /** A token: `spring_ns`, `bounce`, `delay_ns`, `ns` and `value` where it has them, and the four numbers of its curve. */
    class Token(val numbers: Map<String, Double>, val curve: Curve?)

    val tokens: Map<String, Token> = Regex("\"(\\w+)\": \\{(.*?)\\}", RegexOption.DOT_MATCHES_ALL)
        .findAll(text.substringAfter("\"tokens\": {").substringBefore("\"traces\": [")).associate { token ->
            val curve = Regex("\"curve\": \\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(token.groupValues[2])?.let { found ->
                found.groupValues[1].split(',').map { it.trim().toDouble() }.let { (a, b, c, d) -> Curve(a, b, c, d) }
            }
            token.groupValues[1] to Token(Regex("\"(\\w+)\": ([-\\d.e]+)").findAll(token.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].toDouble() }, curve)
        }

    class Turn(val after: Int, val to: Double, val speed: Double?, val speedWas: Double)
    class Trace(
        val name: String, val spring: Spring, val rest: Double?, val to: Double, val speed: Double, val whole: Boolean, val turn: Turn?,
        val at: List<Long>, val values: List<Double>,
    )

    /** Times are whole parts of 2^20 of a second there, and the nearest nanosecond here. */
    val traces: List<Trace> = text.substringAfter("\"traces\": [").split("\"at\": ").drop(1).map { trace ->
        fun word(name: String, from: String = trace) = Regex("\"$name\": \"?([^\",\\n]*)\"?").find(from)!!.groupValues[1]
        val turn = trace.substringAfter("\"turn\": ").takeIf { it.startsWith("{") }?.substringBefore("}")
        val rest = if (turn == null) trace else trace.replace(turn, "")
        Trace(
            Regex("\"name\": \"(.*?)\"").find(trace)!!.groupValues[1], Spring(Duration.nanos(word("spring_ns")), word("bounce").toDouble()), word("rest").toDoubleOrNull(),
            word("to", rest).toDouble(), word("speed", rest).toDouble(), word("whole").toBoolean(),
            turn?.let { Turn(word("after", it).toInt(), word("to", it).toDouble(), word("speed", it).toDoubleOrNull(), word("speed_was", it).toDouble()) },
            trace.trimStart().substring(1).substringBefore('"').split(' ').map { Math.round(it.toLong() * 1e9 / 1_048_576) },
            word("values").split(' ').map(String::toDouble),
        )
    }

    /** Duration, bounce, target, speed, and when SwiftUI says that it is over. */
    val settling: List<List<Double>> = text.substringAfter("\"settling\": [").substringBefore(']').split(',').map { row -> row.trim().trim('"').split(' ').map(String::toDouble) }

    private object Duration { fun nanos(text: String) = with(kotlin.time.Duration) { text.toLong().nanoseconds } }
}
