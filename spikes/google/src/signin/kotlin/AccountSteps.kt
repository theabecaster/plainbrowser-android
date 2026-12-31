package com.plainbrowser.spike.google

import android.app.Activity
import android.app.Application
import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import kotlin.coroutines.resume

/** driver/fixture.py on the emulator's computer: it hands out fixed requests and writes down what comes back. */
private suspend fun fixture(path: String, answer: String? = null): String = withContext(Dispatchers.IO) {
    val connection = URL("http://127.0.0.1:18081/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    connection.connectTimeout = 5_000
    connection.readTimeout = 5_000
    if (answer != null) {
        connection.doOutput = true
        connection.outputStream.use { it.write(answer.toByteArray()) }
    }
    connection.inputStream.use { it.readBytes().decodeToString() }
}

private suspend fun createRestoreKey(context: Context, cloud: Boolean): String {
    val made = CredentialManager.create(context).createCredential(context, CreateRestoreCredentialRequest(fixture("create"), isCloudBackupEnabled = cloud)) as CreateRestoreCredentialResponse
    fixture("made", made.responseJson)
    return "key ${JSONObject(made.responseJson).getString("id").length} characters"
}

private suspend fun readRestoreKey(context: Context): String {
    val found = CredentialManager.create(context).getCredential(context, GetCredentialRequest(listOf(GetRestoreCredentialOption(fixture("get"))))).credential as RestoreCredential
    return "signed, fixture says ${fixture("signed", found.authenticationResponseJson)}"
}

/** The system's own prompt, with the permission USE_BIOMETRIC alone. */
private suspend fun unlock(activity: Activity): String = suspendCancellableCoroutine { waiting ->
    BiometricPrompt.Builder(activity).setTitle("Fixture").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
        .authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(code: Int, words: CharSequence) = waiting.resume("refused $code: $words")
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = waiting.resume("unlocked")
        })
}

val steps: Map<String, suspend (Activity) -> String> = mapOf(
    "passkeyMake" to { CredentialManager.create(it).createCredential(it, CreatePublicKeyCredentialRequest(fixture("create"))).type },
    "passkeyGet" to { CredentialManager.create(it).getCredential(it, GetCredentialRequest(listOf(GetPublicKeyCredentialOption(fixture("get"))))).credential.type },
    "google" to {
        val option = GetSignInWithGoogleOption.Builder("fixture.apps.googleusercontent.com").setNonce("fixture").build()
        CredentialManager.create(it).getCredential(it, GetCredentialRequest(listOf(option))).credential.type
    },
    "unlock" to { unlock(it) },
    "restoreMakeCloud" to { createRestoreKey(it, cloud = true) },
    "restoreMake" to { it.filesDir.resolve("kept").writeText("something to back up"); createRestoreKey(it, cloud = false) },
    "restoreGet" to { readRestoreKey(it) },
    "restoreClear" to { CredentialManager.create(it).clearCredentialState(ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL)); "cleared" },
)

/** Android runs this in a process with its own Application class in place of ours (restricted mode). */
class RestoreAgent : BackupAgent() {
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) = Unit

    override fun onRestoreFinished() {
        say("agent begins, application ${if (applicationContext.javaClass == Application::class.java) "is Android's own" else applicationContext.javaClass.name}")
        val answer = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(15_000) { runCatching { readRestoreKey(this@RestoreAgent) }.getOrElse { "refused ${it.javaClass.name}: ${it.message}" } }
        }
        say("agent ends: ${answer ?: "no answer in 15 s"}")
    }
}
