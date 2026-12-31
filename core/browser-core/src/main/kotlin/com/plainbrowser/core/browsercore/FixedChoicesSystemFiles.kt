package com.plainbrowser.core.browsercore

// Calendar, contact and AR files a page sends (docs/decisions.md, "Calendar, contact and AR files").

/**
 * The largest calendar file (`.ics`) Plain reads for the Add to Calendar sheet. One event is a few KB; a file this size is a whole
 * calendar, which the sheet can't take anyway. A bigger file is saved as a normal download, so a hostile server can't make Plain read a
 * huge one.
 */
val FixedChoices.calendarFileMaxBytes get() = 1024L * 1024
/**
 * The largest contact card (`.vcf`) Plain reads for the New Contact sheet: a card with a photo is tens to hundreds of KB. Bigger is saved
 * as a download.
 */
val FixedChoices.contactFileMaxBytes get() = 5L * 1024 * 1024
/**
 * The largest 3D model (`.usdz`) Plain opens in AR Quick Look straight from the page. Apple's own AR gallery models are 1 to 30 MB. Quick
 * Look reads it from disk, not memory; a bigger file is kept in Downloads, where Quick Look still opens it.
 */
val FixedChoices.arModelMaxBytes get() = 200L * 1024 * 1024
/**
 * The most repeats of one alert in a calendar file (VALARM REPEAT), each added as an alert of its own. Real invitations use 0 to 3
 * ("remind me again"); a file asking for more is saved as a download rather than filling the event with alerts.
 */
val FixedChoices.calendarAlarmRepeatsMax get() = 10
/**
 * The most alerts one calendar file may give its event, repeats included. Each is built on the main thread with the Add to Calendar sheet,
 * so the work stays small whatever the file holds; real invitations have one to three. More, and the file is saved as a download.
 */
val FixedChoices.calendarAlarmsMax get() = 20
