package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// The launch hold: the restored page's picture while the page itself loads.

/**
 * A restored tab whose load has not begun this long after the saved session came back is started by the launch hold itself, instead of the
 * picture giving way to a page that was never asked for. The restore normally starts it within a frame; two seconds is far past that and
 * still inside the time a person reads the picture as the page.
 */
val FixedChoices.launchHoldStartAfter get() = 2.seconds
/**
 * A load that still has not begun after this long gives way to the tab's error state with Reload. Ten seconds: a start is a matter of
 * frames, so anything this late will not come by itself. A running load has no limit here: it ends by its paint, its failure, Stop or a
 * navigation; cutting a slow page off would be worse than waiting for it (design lead, 2026-12-16).
 */
val FixedChoices.launchHoldNeverStarted get() = 10.seconds
/**
 * A load that ended this long ago without the paint probe seeing it paint: the page is what there is, and the picture lets it go. The
 * probe can miss a page that has drawn; the picture then held, taking every touch, for good (2026-12-17). The probe answers within a few
 * frames of the load's end, so what it has not seen by 1.5 s it will not see.
 */
val FixedChoices.launchHoldAfterLoad get() = 1500.milliseconds
