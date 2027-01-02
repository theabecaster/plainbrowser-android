package com.plainbrowser.platform.android

import com.plainbrowser.platform.android.AccessState.ALLOWED
import com.plainbrowser.platform.android.AccessState.BLOCKED_BY_POLICY
import com.plainbrowser.platform.android.AccessState.CANNOT_RUN_NOW
import com.plainbrowser.platform.android.AccessState.DENIED
import com.plainbrowser.platform.android.AccessState.DENIED_FOR_GOOD
import com.plainbrowser.platform.android.AccessState.NEVER_ASKED
import com.plainbrowser.platform.android.AccessState.NO_RECOGNIZER
import com.plainbrowser.platform.android.AccessState.SWITCHED_OFF
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Plain needs from the phone and somebody can switch off (docs/plan/01, DA-052). */
enum class SystemFeature { CAMERA, MICROPHONE, LOCATION, SAVING_PICTURES, NETWORK, LOCAL_NETWORK, DICTATION, NOTIFICATIONS }

/** What Android lets Plain do with a feature right now. The words and what Plain offers are the shell's. */
enum class AccessState {
    NEVER_ASKED,
    ALLOWED,
    /** Refused, and Android still asks again. */
    DENIED,
    /** Android answers for the person, without a question: only the phone's settings help. */
    DENIED_FOR_GOOD,
    /** Whoever manages the phone does not allow it. */
    BLOCKED_BY_POLICY,
    /** Location is off for the whole phone. */
    SWITCHED_OFF,
    /** The phone has no recognizer that keeps speech on it. */
    NO_RECOGNIZER,
    /** It has one, and Plain cannot reach it now. */
    CANNOT_RUN_NOW,
}

/** The phone, as [SystemAccess] asks it. [AndroidPhone] is the real one. */
internal interface AccessPhone {
    /** Any of the feature's permissions: a person may give the rough location alone. */
    fun isGranted(feature: SystemFeature): Boolean
    fun isRevokedByPolicy(feature: SystemFeature): Boolean
    val isCameraOffByPolicy: Boolean
    val isLocationOn: Boolean
    /** Android keeps the network from Plain, not: there is none. */
    val isNetworkClosed: Boolean
    val hasOnDeviceRecognizer: Boolean
    val seesRecognizer: Boolean
}

/**
 * What Android itself does not tell: whether it has asked, and whether the person has refused before. "Never asked" and "denied for good" look
 * the same without it.
 */
internal interface AccessMemory {
    fun read(): Set<String>
    fun write(facts: Set<String>)
}

/**
 * One answer for each feature. A permission's state is not in one place on Android: what the phone says and what we remember make it together.
 *
 * A person can put "ask every time" back in the settings, and Android does not say so. So [AccessState.DENIED_FOR_GOOD] decides words, never whether to
 * ask: asking then costs nothing, because Android answers at once and shows nothing.
 *
 * [mayExplain] is `Activity.shouldShowRequestPermissionRationale` for any of the feature's permissions, read by the caller on its screen.
 */
class SystemAccess internal constructor(
    private val phone: AccessPhone,
    private val memory: AccessMemory,
    /** A test's answers (`-PlainSystemAccess`). They win. */
    private val scripted: Map<SystemFeature, AccessState> = emptyMap(),
    background: CoroutineDispatcher = Dispatchers.IO,
) {
    /** One at a time: each may change what is remembered. */
    private val turn = background.limitedParallelism(1)
    /** Read once: nobody else writes it. */
    private var facts: Set<String>? = null

    suspend fun state(feature: SystemFeature, mayExplain: Boolean): AccessState = scripted[feature] ?: withContext(turn) { read(feature, mayExplain) }

    /**
     * After Android's question for [feature] was answered, or answered itself.
     *
     * @param wasShown false: no question came up. A no is then the settings', where somebody may have taken away what was given
     */
    suspend fun answered(feature: SystemFeature, mayExplain: Boolean, wasShown: Boolean = true): AccessState = scripted[feature] ?: withContext(turn) { read(feature, mayExplain, if (wasShown) listOf(::asked) else listOf(::asked, ::refused)) }

    private fun read(feature: SystemFeature, mayExplain: Boolean, learned: List<(SystemFeature) -> String> = emptyList()): AccessState = when (feature) {
        SystemFeature.CAMERA -> if (phone.isCameraOffByPolicy) BLOCKED_BY_POLICY else permission(feature, mayExplain, learned)
        SystemFeature.MICROPHONE, SystemFeature.LOCAL_NETWORK, SystemFeature.NOTIFICATIONS -> permission(feature, mayExplain, learned)
        SystemFeature.LOCATION -> permission(feature, mayExplain, learned).let { if (it == ALLOWED && !phone.isLocationOn) SWITCHED_OFF else it }
        // Adding a picture of our own to the gallery needs no permission. Only a write that fails brings a notice.
        SystemFeature.SAVING_PICTURES -> ALLOWED
        SystemFeature.NETWORK -> if (phone.isNetworkClosed) DENIED else ALLOWED
        SystemFeature.DICTATION -> when {
            !phone.hasOnDeviceRecognizer -> NO_RECOGNIZER
            !phone.seesRecognizer -> CANNOT_RUN_NOW
            else -> permission(SystemFeature.MICROPHONE, mayExplain, learned)
        }
    }

    private fun permission(feature: SystemFeature, mayExplain: Boolean, learned: List<(SystemFeature) -> String>): AccessState {
        if (phone.isGranted(feature)) {
            // Android may take it back by itself, after "only this time" or months without use, and then asks as if for the first time.
            remember(known() - asked(feature) - refused(feature))
            return ALLOWED
        }
        if (phone.isRevokedByPolicy(feature)) return BLOCKED_BY_POLICY
        // Android wants us to explain after the first refusal, and no more after the last one.
        if (mayExplain) {
            remember(known() + asked(feature) + refused(feature))
            return DENIED
        }
        remember(known() + learned.map { it(feature) })
        return when {
            refused(feature) in known() -> DENIED_FOR_GOOD
            // Asked, and closed without an answer: it asks again.
            asked(feature) in known() -> DENIED
            else -> NEVER_ASKED
        }
    }

    private fun known(): Set<String> = facts ?: memory.read().also { facts = it }

    private fun remember(next: Set<String>) {
        if (next == known()) return
        memory.write(next)
        facts = next
    }

    private fun asked(feature: SystemFeature) = "asked ${feature.name}"
    private fun refused(feature: SystemFeature) = "refused ${feature.name}"
}
