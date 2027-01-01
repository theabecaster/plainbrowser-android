package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.browsercore.trackerHostsShown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The last 30 days of the window's profile. */
interface PrivacyReportStore {
    suspend fun report(): PrivacyReportSummary

    /**
     * Once it listens, then after each change of this profile's rows, whoever made it: another window has the same report. It says how many deletes there were, for
     * only after a delete what is shown may not stay until the next answer.
     */
    fun changes(): Flow<Int>
}

/**
 * @property summary null until it was read
 * @property hasFailed the last read did, which is not an empty report
 */
data class PrivacyReportState(val summary: PrivacyReportSummary? = null, val hasFailed: Boolean = false)

/** The last 30 days (`PrivacyReportModel` in PrivacyReportView.swift). On the main thread. */
class PrivacyReportModel(private val store: PrivacyReportStore, private val scope: CoroutineScope) {
    private val shown = MutableStateFlow(PrivacyReportState())
    val state: StateFlow<PrivacyReportState> = shown.asStateFlow()
    private var follows: Job? = null
    private var read: Job? = null

    /** What was read before stays until this has ended, or something was deleted. */
    fun load() {
        close()
        follows = scope.launch {
            var deletes: Int? = null
            try {
                store.changes().collect {
                    if (deletes != null && it != deletes) shown.value = PrivacyReportState()
                    deletes = it
                    readAgain()
                }
            } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) {
                read?.cancel()
                shown.value = PrivacyReportState(hasFailed = true)
            }
        }
    }

    private fun readAgain() {
        read?.cancel()
        read = scope.launch {
            val next = try { PrivacyReportState(store.report()) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { PrivacyReportState(hasFailed = true) }
            // A read that the database has begun ends all the same.
            ensureActive()
            shown.value = next
        }
    }

    /** The screen has gone. */
    fun close() {
        follows?.cancel()
        read?.cancel()
    }
}

/** [PageReport], as its screen says it. */
class PageTrackersReport(page: PageReport, days: () -> PrivacyReportModel) {
    val site = page.site

    /** The way to the last 30 days. Null for a private page, whatever window the report is opened in. */
    val days: PrivacyReportModel? = if (page.isPrivate) null else days()

    /** [others]: the hosts that the page asked, where they say more than the tracker's own name. */
    data class Row(val tracker: String, val others: String?) {
        override fun toString() = "Row"
    }

    val rows = page.trackers.sorted.map { (tracker, hosts) -> Row(tracker, hosts.filter { it != tracker && it != "www.$tracker" }.joinToString(", ").ifEmpty { null }?.let(::shortened)) }
}

/** The middle goes, as from two lines that are too short. */
private fun shortened(hosts: String): String {
    val half = FixedChoices.trackerHostsShown / 2
    return if (hosts.length <= 2 * half) hosts else hosts.take(half) + "…" + hosts.takeLast(half)
}
