package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// People Nearby (docs/research/nearby.md).

/**
 * A broadcast token is replaced this often while the view is open: a token heard once soon stops naming anyone, and the server's 10-minute
 * life covers a slow publish.
 */
val FixedChoices.nearbyTokenRotation get() = 4.minutes
/**
 * A token is never advertised longer than this, even when no fresh one could be published (offline): a minute inside the server's
 * 10-minute life, so a phone that can't rotate stops broadcasting rather than carrying one token for as long as it is open.
 */
val FixedChoices.nearbyAdvertiseMax get() = 9.minutes
/**
 * What the server said a heard token names is trusted this long, then asked again: a little over one rotation, so a recorded token
 * replayed later can't keep someone on the list.
 */
val FixedChoices.nearbyNamingLife get() = 5.minutes
/**
 * A person not heard for this long leaves the list: three missed answers (one every `nearbyProbeInterval`), so one dropped packet never
 * hides anyone, and someone who walked off or closed it goes within half a minute.
 */
val FixedChoices.nearbyForget get() = 30.seconds
/** Heard tokens are asked about at most this often, in one request. */
val FixedChoices.nearbyResolveInterval get() = 1.seconds
/**
 * A token the server did not name (someone blocked, or a token that just rotated) is not asked about again for this long, against the
 * 600-an-hour limit.
 */
val FixedChoices.nearbyUnknownRetry get() = 1.minutes
/** Offline or busy: the token is published again by itself this often, so the list fills when the signal returns without a tap. */
val FixedChoices.nearbyRetryInterval get() = 10.seconds
/** The server's limit on ids per resolve (wire §8A). */
val FixedChoices.nearbyResolveBatch get() = 16
/**
 * A phone found on the network is checked this often with a bare connection (no data): Bonjour keeps a phone that walked off in its list
 * for minutes, so only a phone that answers counts as here.
 */
val FixedChoices.nearbyProbeInterval get() = 10.seconds
/** A check that gets no answer in this long counts as missed. */
val FixedChoices.nearbyProbeTimeout get() = 5.seconds
/** Checks at once: a crowded room never opens more connections than this. */
val FixedChoices.nearbyProbesAtOnce get() = 4
/**
 * Phones followed at once: anything beyond is left out, so a flood of fake services can't turn into a flood of connections or server
 * requests.
 */
val FixedChoices.nearbyPeersAtMost get() = 64
/**
 * A phone that missed this many checks in a row is checked only every `nearbyProbeBackoff`, and is the first to give up its place to a
 * newcomer when `nearbyPeersAtMost` is full.
 */
val FixedChoices.nearbyProbeMisses get() = 3
val FixedChoices.nearbyProbeBackoff get() = 1.minutes
/**
 * Connections this phone's own listener takes per second; more wait or are refused by the system. Each is closed unread, and 64 phones
 * checking every 10 s make about 6.
 */
val FixedChoices.nearbyConnectionsPerSecond get() = 16
/**
 * This phone's last names it never checks or hears: the browser finds its own service too, and Bonjour can keep a rotated name for a while
 * (8 names: over half an hour of rotations).
 */
val FixedChoices.nearbyOwnNamesKept get() = 8
/** A browser or listener that failed (the network changed under it) is made again after this. */
val FixedChoices.nearbyRestartDelay get() = 3.seconds
/**
 * Local Network refused (or iOS's alert still up, which refuses until it is answered): the browser is made again this often, so an Allow
 * takes effect while the view stays open.
 */
val FixedChoices.nearbyDeniedRetry get() = 2.seconds
/**
 * A listener whose service the system has not registered in this long is made again: a phone that can't be found is never left looking as
 * if it could.
 */
val FixedChoices.nearbyRegisterTimeout get() = 5.seconds
/** Open this long with nobody found: the view says so, with what to try (never a spinner that runs forever). */
val FixedChoices.nearbyQuietAfter get() = 20.seconds
/**
 * On a local network, the server is asked this often who else is on the view behind the same address (`POST /v1/nearby/around`): someone
 * opening it shows within a couple of seconds, even where Bonjour can't reach (Local Network off, a router that drops it).
 */
val FixedChoices.nearbyAroundInterval get() = 2.seconds
/** Open for `nearbyAroundFastFor`, the ask slows to this, under the server's limit. */
val FixedChoices.nearbyAroundSlowInterval get() = 5.seconds
val FixedChoices.nearbyAroundFastFor get() = 1.minutes
/** Someone the server stopped naming for this long leaves the list (they closed the view). */
val FixedChoices.nearbyAroundForget get() = 8.seconds
/**
 * This phone's meet codes (the `n` an Add from People Nearby carries) are recognized this long: a little over two rotations, so an Add
 * tapped just before a rotation still lands live.
 */
val FixedChoices.nearbyCodeLife get() = 10.minutes
