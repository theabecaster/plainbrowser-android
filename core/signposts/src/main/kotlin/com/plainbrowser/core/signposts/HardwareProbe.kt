package com.plainbrowser.core.signposts

import java.util.concurrent.atomic.AtomicLong

/**
 * What the phone's hardware answered, for the phone check before a test build (`scripts/phone-check.sh`): an emulator has no motion, no
 * haptics and no real camera, so a test there can pass while a phone fails. Each count goes up where the hardware answers, and only after
 * [turnOn], which `-PlainHardwareProbe` calls; a release build does not know that argument.
 */
object HardwareProbe {
    private val motionSamples = AtomicLong()
    private val hapticFires = AtomicLong()
    private val hapticEngineStarts = AtomicLong()
    private val cameraFrames = AtomicLong()

    @Volatile var isOn = false
        private set

    fun turnOn() { isOn = true }

    /** A motion sample was delivered (the Passport card's tilt). */
    fun motionSample() = count(motionSamples)
    /** A haptic was asked of the system. */
    fun hapticFired() = count(hapticFires)
    /** The haptics of the phone answered when they were started. */
    fun hapticEngineStarted() = count(hapticEngineStarts)
    /** The scanner got a picture from the camera. */
    fun cameraFrame() = count(cameraFrames)

    /** The counts, in the form the phone check reads. */
    val line get() = "motion=$motionSamples hapticFires=$hapticFires hapticEngine=$hapticEngineStarts cameraFrames=$cameraFrames"

    private fun count(what: AtomicLong) { if (isOn) what.incrementAndGet() }
}
