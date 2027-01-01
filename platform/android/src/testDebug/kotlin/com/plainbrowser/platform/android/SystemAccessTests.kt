package com.plainbrowser.platform.android

import android.net.NetworkCapabilities
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature.*
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Every state of DA-052 on a scripted phone. */
class SystemAccessTests {
    private class Phone(
        val granted: MutableSet<SystemFeature> = mutableSetOf(), val revoked: MutableSet<SystemFeature> = mutableSetOf(), override var isCameraOffByPolicy: Boolean = false,
        override var isLocationOn: Boolean = true, override var isNetworkClosed: Boolean = false, override var hasOnDeviceRecognizer: Boolean = true, override var seesRecognizer: Boolean = true,
    ) : AccessPhone {
        override fun isGranted(feature: SystemFeature) = feature in granted
        override fun isRevokedByPolicy(feature: SystemFeature) = feature in revoked
    }

    private class Memory(var facts: Set<String> = emptySet()) : AccessMemory {
        var writes = 0
        override fun read() = facts
        override fun write(facts: Set<String>) { writes++; this.facts = facts }
    }

    private val phone = Phone()
    private val memory = Memory()
    private var access = SystemAccess(phone, memory)

    private fun state(feature: SystemFeature, mayExplain: Boolean = false) = runBlocking { access.state(feature, mayExplain) }
    private fun answered(feature: SystemFeature, mayExplain: Boolean = false) = runBlocking { access.answered(feature, mayExplain) }
    private fun newProcess() { access = SystemAccess(phone, memory) }

    @Test fun aPermissionFromTheFirstQuestionToTheLast() {
        assertEquals(NEVER_ASKED, state(MICROPHONE))
        assertEquals(DENIED, answered(MICROPHONE, mayExplain = true))
        newProcess()
        assertEquals(DENIED, state(MICROPHONE, mayExplain = true))
        assertEquals(DENIED_FOR_GOOD, answered(MICROPHONE))
        newProcess()
        assertEquals(DENIED_FOR_GOOD, state(MICROPHONE))
        assertEquals("another permission is its own", NEVER_ASKED, state(CAMERA))
        phone.granted += MICROPHONE
        assertEquals(ALLOWED, state(MICROPHONE))
    }

    @Test fun aQuestionClosedWithoutAnAnswerIsAskedAgain() {
        assertEquals(DENIED, answered(CAMERA))
        newProcess()
        assertEquals(DENIED, state(CAMERA))
    }

    /** "Only this time", and Android's own clean-up of apps that nobody opens. */
    @Test fun whatAndroidTakesBackCountsAsNeverAsked() {
        answered(LOCATION, mayExplain = true)
        phone.granted += LOCATION
        assertEquals(ALLOWED, state(LOCATION))
        phone.granted -= LOCATION
        newProcess()
        assertEquals(NEVER_ASKED, state(LOCATION))
    }

    /** Android reports it like a permission that was never asked for, and answers our question without showing it. */
    @Test fun whatTheSettingsTookAwayNeedsTheSettings() {
        for (feature in listOf(CAMERA, LOCATION)) {
            phone.granted += feature
            assertEquals(ALLOWED, state(feature))
            phone.granted -= feature
            assertEquals(NEVER_ASKED, state(feature))
            assertEquals(DENIED_FOR_GOOD, runBlocking { access.answered(feature, mayExplain = false, wasShown = false) })
            newProcess()
            assertEquals(DENIED_FOR_GOOD, state(feature))
            phone.granted += feature
            assertEquals(ALLOWED, state(feature))
        }
    }

    @Test fun aPolicyIsNotTheirRefusal() {
        phone.isCameraOffByPolicy = true
        phone.granted += CAMERA
        assertEquals("a policy closes a camera that was allowed", BLOCKED_BY_POLICY, state(CAMERA))
        phone.revoked += MICROPHONE
        assertEquals(BLOCKED_BY_POLICY, state(MICROPHONE))
        assertEquals(BLOCKED_BY_POLICY, state(DICTATION))
        assertEquals(NEVER_ASKED, state(LOCATION))
    }

    @Test fun thePhonesLocationSwitchCountsOnlyOncePlainMay() {
        phone.isLocationOn = false
        assertEquals(NEVER_ASKED, state(LOCATION))
        phone.granted += LOCATION
        assertEquals(SWITCHED_OFF, state(LOCATION))
    }

    @Test fun dictateNeedsARecognizerFirst() {
        assertEquals(NEVER_ASKED, state(DICTATION))
        assertEquals("closed without an answer", DENIED, answered(DICTATION))
        answered(DICTATION, mayExplain = true)
        assertEquals("one permission, two features", DENIED_FOR_GOOD, state(MICROPHONE))
        phone.granted += MICROPHONE
        assertEquals(ALLOWED, state(DICTATION))
        phone.isNetworkClosed = true
        assertEquals("speech stays on the phone", ALLOWED, state(DICTATION))
        phone.seesRecognizer = false
        assertEquals(CANNOT_RUN_NOW, state(DICTATION))
        phone.hasOnDeviceRecognizer = false
        assertEquals(NO_RECOGNIZER, state(DICTATION))
    }

    @Test fun theNetworkAndPictures() {
        assertEquals(ALLOWED, state(NETWORK))
        phone.isNetworkClosed = true
        assertEquals(DENIED, state(NETWORK))
        assertEquals(ALLOWED, state(SAVING_PICTURES))
    }

    /** A VPN stands on another network and names that too. */
    @Test fun whichNetworkIsClosed() {
        val (mobile, wifi, vpn, cable) = listOf(NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_ETHERNET)
        for ((over, kind) in listOf(setOf(mobile) to ClosedNetwork.MOBILE, setOf(wifi) to ClosedNetwork.WIFI, setOf(vpn, wifi) to ClosedNetwork.OTHER, setOf(cable) to ClosedNetwork.OTHER, emptySet<Int>() to ClosedNetwork.OTHER))
            assertEquals(kind, kindOf(over::contains))
    }

    @Test fun onlyWhatChangesIsWritten() {
        repeat(3) { state(CAMERA) }
        assertEquals(0, memory.writes)
        repeat(3) { answered(CAMERA, mayExplain = true) }
        assertEquals(1, memory.writes)
    }

    @Test fun aScriptWins() {
        phone.granted += SystemFeature.entries
        access = SystemAccess(phone, memory, scriptedAccess("camera=deniedForGood,notifications=quiet,savingPictures=blockedByPolicy,network=denied"))
        assertEquals(listOf(DENIED_FOR_GOOD, BLOCKED_BY_POLICY, DENIED, ALLOWED), listOf(CAMERA, SAVING_PICTURES, NETWORK, MICROPHONE).map { state(it) })
        assertEquals(DENIED_FOR_GOOD, answered(CAMERA))
        AccessState.entries.forEach { state -> assertEquals(1, scriptedAccess("location=" + state.name.lowercase().replace(Regex("_(.)")) { it.groupValues[1].uppercase() }).size) }
        assertEquals(mapOf(NETWORK to DENIED), scriptedAccess("cellular=denied"))
        for (wrong in listOf("camra=denied", "camera=no", "camera", "")) assertThrows(IllegalStateException::class.java) { scriptedAccess(wrong) }
    }

    @Test fun theFileKeepsTheFactsAndSurvivesAnything() {
        val folder = Files.createTempDirectory("access").toFile()
        try {
            val file = AccessFile { folder.resolve("Plain/access") }
            assertEquals(emptySet<String>(), file.read())
            file.write(setOf("asked CAMERA", "refused CAMERA"))
            assertEquals(setOf("asked CAMERA", "refused CAMERA"), AccessFile { folder.resolve("Plain/access") }.read())
            // Its folder is a file: neither a read nor a write may throw.
            folder.resolve("blocked").writeText("x")
            AccessFile { folder.resolve("blocked/access") }.apply { write(setOf("asked CAMERA")); assertEquals(emptySet<String>(), read()) }
        } finally {
            folder.deleteRecursively()
        }
    }
}
