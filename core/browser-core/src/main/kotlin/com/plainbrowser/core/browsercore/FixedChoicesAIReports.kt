package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds

// Reporting a summary (Summarize Page, Browse for Me): the limits of `POST /v1/ai-reports`, shared with the server and the iPhone
// (docs/privacy.md, "Reporting a summary").

/**
 * The report's copy of a Browse for Me search, at most this many UTF-8 bytes. The search itself always uses the whole query: only the copy
 * is cut.
 */
val FixedChoices.aiReportQueryBytes get() = 512
/**
 * A longer query is cut to whole characters (extended grapheme clusters) within this many bytes, then "…" (3 bytes) is added, so the copy
 * never exceeds `aiReportQueryBytes` and never splits a character.
 */
val FixedChoices.aiReportQueryCutBytes get() = aiReportQueryBytes - 3
/**
 * The answer as shown, without citation marks, at most this many bytes (cut by the same rule: a summary is far shorter, so this only
 * guards the request's size).
 */
val FixedChoices.aiReportAnswerBytes get() = 8192
/** At most this many source addresses: Browse for Me reads at most `browseSources`. */
val FixedChoices.aiReportSources get() = browseSources
/** An address longer than this after the URL rule is cut to its scheme and host. */
val FixedChoices.aiReportURLBytes get() = 2048
/**
 * A report's request gives up after this long: the sheet says it couldn't send and stays open for one more try. Nothing is queued or kept
 * on the phone.
 */
val FixedChoices.aiReportSendTimeout get() = 15.seconds
