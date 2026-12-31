package com.plainbrowser.spike.engine

import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import org.json.JSONArray

/**
 * The app's own time for each of its frames, in microseconds. The system's word on lateness is `DEADLINE`: a frame whose whole time is below it "hit its intended deadline and there was no jank
 * visible to the user" (FrameMetrics). The parts say what a long frame was busy with, or waited for.
 */
class FrameTimes(private val window: Window) {
    private val thread = HandlerThread("times").apply { start() }
    private val found = mutableListOf<List<Long>>()
    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        synchronized(found) { found += PARTS.values.map { part -> part.sumOf { metrics.getMetric(it) } / 1_000 } }
    }

    init { window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }

    fun begin() = synchronized(found) { found.clear() }
    private fun found() = synchronized(found) { found.toList() }

    fun end() {
        window.removeOnFrameMetricsAvailableListener(listener)
        thread.quitSafely()
    }

    /** Into the record, in lines that the log takes whole. */
    fun note(record: Record, name: String) = found().chunked(LINE).forEach { part ->
        record.add("times", "of" to name, *PARTS.keys.mapIndexed { i, key -> key to JSONArray(part.map { it[i] }) }.toTypedArray())
    }

    private companion object {
        const val LINE = 60             // frames: the log cuts a line at some 4,000 bytes
        val PARTS = mapOf(
            "whole" to listOf(FrameMetrics.TOTAL_DURATION), "deadline" to listOf(FrameMetrics.DEADLINE), "gpu" to listOf(FrameMetrics.GPU_DURATION),
            "views" to listOf(FrameMetrics.UNKNOWN_DELAY_DURATION, FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION),
            "sync" to listOf(FrameMetrics.SYNC_DURATION), "commands" to listOf(FrameMetrics.COMMAND_ISSUE_DURATION), "swap" to listOf(FrameMetrics.SWAP_BUFFERS_DURATION),
        )
    }
}
