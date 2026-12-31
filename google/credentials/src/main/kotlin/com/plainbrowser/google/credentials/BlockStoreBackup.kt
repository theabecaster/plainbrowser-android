package com.plainbrowser.google.credentials

import android.content.Context
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.BlockstoreClient
import com.google.android.gms.auth.blockstore.DeleteBytesRequest
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.tasks.Task
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.messages.BackupUnavailable
import com.plainbrowser.engine.messages.KeyBackup
import com.plainbrowser.engine.messages.NoKeyBackup
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Block Store, or nothing on a phone without Play services and in an isolated run, which must not reach what the person keeps there. */
suspend fun phoneKeyBackup(context: Context): KeyBackup = withContext(Dispatchers.IO) {
    fun state() = GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context)
    if (TestIsolation.isActive || state() in NEVER) NoKeyBackup else BlockStoreBackup(Blockstore.getClient(context)) { state() == ConnectionResult.SUCCESS }
}

/** They are not on this phone. What an update or a setting would mend is "not now" instead, and is not even tried: the library could ask the person about it. */
private val NEVER = setOf(ConnectionResult.SERVICE_MISSING, ConnectionResult.SERVICE_INVALID)

/** Google's Block Store: 16 entries for each app, held by Play services outside of Plain's own data (docs/plan/04, D3). */
internal class BlockStoreBackup(private val client: BlockstoreClient, private val canBeUsed: () -> Boolean) : KeyBackup {
    private suspend fun <T> ask(question: BlockstoreClient.() -> Task<T>): T =
        withContext(Dispatchers.IO) { if (canBeUsed()) client.question().answer() else throw BackupUnavailable() }

    override suspend fun entries(): Map<String, ByteArray> =
        ask { retrieveBytes(RetrieveBytesRequest.Builder().setRetrieveAll(true).build()) }.blockstoreDataMap.mapValues { (_, data) -> data.bytes }

    override suspend fun isCloudEncrypted(): Boolean = ask { isEndToEndEncryptionAvailable }

    override suspend fun store(name: String, content: ByteArray, toCloud: Boolean) {
        // Theirs until they have ended, whatever becomes of [content] and of who waits here.
        val stored = ask {
            val own = content.clone()
            var isTheirs = false
            try {
                storeBytes(StoreBytesData.Builder().setKey(name).setBytes(own).setShouldBackupToCloud(toCloud).build()).also { isTheirs = true }.addOnCompleteListener(Runnable::run) { own.fill(0) }
            } finally {
                if (!isTheirs) own.fill(0)
            }
        }
        if (stored != content.size) throw BackupUnavailable()
    }

    override suspend fun delete(name: String) {
        val _ = ask { deleteBytes(DeleteBytesRequest.Builder().setKeys(listOf(name)).build()) }
    }
}

/** Its error does not go on: nobody promises what its text holds. */
private suspend fun <T> Task<T>.answer(): T = suspendCancellableCoroutine { waiting ->
    val _ = addOnCompleteListener(Runnable::run) { task -> if (task.isSuccessful) waiting.resume(task.result) else waiting.resumeWithException(BackupUnavailable()) }
}
