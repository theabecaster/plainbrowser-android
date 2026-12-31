package com.plainbrowser.engine.messagesandroid

import android.content.Context
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.engine.messages.KeyBackup
import com.plainbrowser.engine.messages.KeyCustody
import com.plainbrowser.platform.android.KeystoreKeys
import com.plainbrowser.platform.android.keyNames
import com.plainbrowser.platform.android.secretsFolder

/** The secrets of Messages on this phone. The app has one of these. An isolated run has its own files and its own keys in the Keystore. */
fun phoneKeyCustody(context: Context, losses: KeyLosses, backup: KeyBackup): KeyCustody =
    KeyCustody(SealedSecrets("$keyNames.messages", KeystoreKeys(context), losses) { secretsFolder(context) }, backup)
