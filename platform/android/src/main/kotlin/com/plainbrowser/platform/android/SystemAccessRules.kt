package com.plainbrowser.platform.android

import com.plainbrowser.core.browsercore.Localized
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.platform.android.SystemAccessRules.isBlocked

/**
 * The one line that tells why a page got nothing. [message] is null for features that no page asks for together: then the shell shows nothing.
 *
 * @param opensSettings false where Plain's page in the phone's settings cannot change it
 * @param isInstruction it says what to do, and stays long enough to be followed
 */
data class AccessNotice(val message: Localized?, val opensSettings: Boolean, val isInstruction: Boolean = false)

/** What Plain says when the phone keeps the camera, the microphone or the location from it: the iPhone's `SystemAccessRules` (docs/plan/03, SH-189). */
object SystemAccessRules {
    /** Plain gets nothing, and asking brings no question. After a first no Android still asks, so [AccessState.DENIED] is not one of these. */
    val AccessState.isBlocked get() = this == AccessState.DENIED_FOR_GOOD || this == AccessState.BLOCKED_BY_POLICY || this == AccessState.SWITCHED_OFF

    /** Names only what is blocked, in the order in which the page asked. Null when nothing is. */
    fun notice(asked: List<SystemFeature>, state: (SystemFeature) -> AccessState): AccessNotice? {
        val blocked = asked.distinct().filter { state(it).isBlocked }
        if (blocked.isEmpty()) return null
        // It wins: the settings could not mend the whole.
        val restricted = blocked.filter { state(it) == AccessState.BLOCKED_BY_POLICY }
        if (restricted.isNotEmpty()) return AccessNotice(line(restricted, RESTRICTED), opensSettings = false)
        if (blocked == listOf(SystemFeature.LOCATION) && state(SystemFeature.LOCATION) == AccessState.SWITCHED_OFF) return AccessNotice(Localized("access.locationOff"), opensSettings = false, isInstruction = true)
        return AccessNotice(line(blocked, OFF), opensSettings = true)
    }

    /**
     * @param remembered the site's own answer
     * @param askedWhileOff it asked while the phone kept the feature from Plain: no answer, and still a row, so that the way to change it is where people look
     * @return null for a site that never asked
     */
    fun siteValue(remembered: Boolean?, askedWhileOff: Boolean, state: AccessState): SitePermissionValue? = when {
        remembered == null && !(askedWhileOff && state.isBlocked) -> null
        state == AccessState.BLOCKED_BY_POLICY -> SitePermissionValue.RESTRICTED
        state == AccessState.SWITCHED_OFF -> SitePermissionValue.LOCATION_OFF
        state.isBlocked -> SitePermissionValue.OFF_IN_SETTINGS
        remembered == true -> SitePermissionValue.ALLOWED
        else -> SitePermissionValue.NOT_ALLOWED_HERE
    }

    /** A page asks for the camera, the microphone, both, or the location: nothing else has a line. */
    private fun line(features: List<SystemFeature>, lines: Map<List<SystemFeature>, Localized>): Localized? = lines[features]

    private val OFF = mapOf(
        listOf(SystemFeature.CAMERA) to Localized("Camera is off for Plain"),
        listOf(SystemFeature.MICROPHONE) to Localized("Microphone is off for Plain"),
        listOf(SystemFeature.LOCATION) to Localized("Location is off for Plain"),
        listOf(SystemFeature.CAMERA, SystemFeature.MICROPHONE) to Localized("Camera and mic are off for Plain"),
        listOf(SystemFeature.MICROPHONE, SystemFeature.CAMERA) to Localized("Mic and camera are off for Plain"),
    )
    private val RESTRICTED = mapOf(
        listOf(SystemFeature.CAMERA) to Localized("Camera is restricted"),
        listOf(SystemFeature.MICROPHONE) to Localized("Microphone is restricted"),
        listOf(SystemFeature.LOCATION) to Localized("Location is restricted"),
        listOf(SystemFeature.CAMERA, SystemFeature.MICROPHONE) to Localized("Camera and mic are restricted"),
        listOf(SystemFeature.MICROPHONE, SystemFeature.CAMERA) to Localized("Mic and camera are restricted"),
    )
}

/**
 * Which sites were told, so that a site that asks on every page brings one line, until the state changes. In memory alone: Plain keeps no list of who asked. A private
 * session has one of its own.
 */
class AccessNoticeMemory {
    private data class Told(val feature: SystemFeature, val state: AccessState, val site: String)

    private val told = HashSet<Told>()

    /** Whether [site] was not told of one of these states. It counts once the notice was on the screen: [told]. */
    fun isNew(asked: Collection<SystemFeature>, site: String, state: (SystemFeature) -> AccessState): Boolean = !told.containsAll(blocked(asked, site, state))
    fun told(asked: Collection<SystemFeature>, site: String, state: (SystemFeature) -> AccessState) { told += blocked(asked, site, state) }

    private fun blocked(asked: Collection<SystemFeature>, site: String, state: (SystemFeature) -> AccessState) = asked.filter { state(it).isBlocked }.map { Told(it, state(it), site) }

    /** The phone lets Plain do something else with [features] now. */
    fun forget(features: Set<SystemFeature>) { told.removeAll { it.feature in features } }
}
