package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Update intros and the intro's Messages step (docs/research/update-intro.md, docs/research/messages-update-intro.md,
// docs/research/messages-placement.md §7).

/**
 * The Messages update intro, and the Messages step in onboarding, ship in every build: the owner approved the release on 2026-12-06, and
 * anyone can sign up from them. Onboarding marks the update intro seen either way, so nobody who onboards meets it later.
 */
val FixedChoices.updateIntroMessagesShips get() = true

/**
 * How long an update intro waits for its check once the splash has ended. The check takes milliseconds, and the splash's dive gives it
 * most of a second. Past this the keyboard is given back and the attempt waits on: a late answer still shows it while the browser is as
 * the launch left it, else the next return to Plain tries again.
 */
val FixedChoices.updateIntroCheckWait get() = 1.seconds

/**
 * A touch reached the app during the splash's fade: once every finger is up, this long for what it started to show (a tapped link's load
 * is decided in the page's process, a few frames later) before the update intro judges the launch screen.
 */
val FixedChoices.updateIntroTouchSettle get() = 300.milliseconds
