package com.plainbrowser.platform.android

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.speech.RecognitionService
import android.os.Build
import android.speech.SpeechRecognizer
import java.io.File
import java.io.IOException

/**
 * What the phone says about each feature. One for the process: it listens to the network from here on.
 *
 * [scripted] is what a debug build was started with (`scriptedAccess`), else empty.
 */
fun systemAccess(context: Context, scripted: Map<SystemFeature, AccessState> = emptyMap()): SystemAccess =
    context.applicationContext.let { app -> SystemAccess(AndroidPhone(app), AccessFile { phoneFolder(app).resolve("access") }, scripted) }

/** The permissions behind a feature, for whoever asks the person. */
val SystemFeature.permissions: List<String>
    get() = when (this) {
        SystemFeature.CAMERA -> listOf(Manifest.permission.CAMERA)
        SystemFeature.MICROPHONE, SystemFeature.DICTATION -> listOf(Manifest.permission.RECORD_AUDIO)
        SystemFeature.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        SystemFeature.LOCAL_NETWORK -> if (Build.VERSION.SDK_INT >= 37) listOf(Manifest.permission.ACCESS_LOCAL_NETWORK) else emptyList()
        SystemFeature.NOTIFICATIONS -> listOf(Manifest.permission.POST_NOTIFICATIONS)
        SystemFeature.SAVING_PICTURES, SystemFeature.NETWORK -> emptyList()
    }

/** Android asks for it from 17 on. Read at every load: cheap, and somebody may have changed it in the settings. */
fun mayUseLocalNetwork(context: Context) = SystemFeature.LOCAL_NETWORK.permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

internal class AndroidPhone(private val context: Context) : AccessPhone {
    /** Asked for at once, so that the answer is there when somebody wants it. */
    private val network = AndroidNetwork(context).closed
    override val isNetworkClosed get() = network.value != null

    override fun isGranted(feature: SystemFeature) = if (feature == SystemFeature.LOCAL_NETWORK) mayUseLocalNetwork(context) else feature.permissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun isRevokedByPolicy(feature: SystemFeature) = feature.permissions.all { context.packageManager.isPermissionRevokedByPolicy(it, context.packageName) }

    override val isCameraOffByPolicy get() = context.getSystemService(DevicePolicyManager::class.java).getCameraDisabled(null)

    override val isLocationOn get() = context.getSystemService(LocationManager::class.java).isLocationEnabled

    /** Deprecated for a later Android and right at target 37: the hint that replaces it is only a wish, and speech could leave the phone. */
    @Suppress("DEPRECATION")
    override val hasOnDeviceRecognizer get() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override val seesRecognizer get() = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).isNotEmpty()
}

/** A line for each fact. One that cannot be read is empty: then Plain asks once more than it had to. */
internal class AccessFile(private val file: () -> File) : AccessMemory {
    override fun read(): Set<String> = try { file().readLines().toSet() } catch (_: IOException) { emptySet() }

    override fun write(facts: Set<String>) {
        val target = file()
        val next = File("${target.path}.next")
        try {
            target.parentFile?.mkdirs()
            next.writeText(facts.sorted().joinToString("\n"))
            if (!next.renameTo(target)) next.delete()
        } catch (_: IOException) {
            // A full disk must not keep a page from its camera. What is known holds until the process ends.
            next.delete()
        }
    }
}
