package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ClientName
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.PlainServer
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.JSONValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the server wants a restore key to sign (docs/plan/05, 4.3). [user] is there when one is made. */
class RestoreChallenge(val id: String, challenge: ByteArray, val rpID: String, user: ByteArray?) {
    private val bytes = challenge.clone()
    private val userBytes = user?.clone()
    val challenge: ByteArray get() = bytes.clone()
    val user: ByteArray? get() = userBytes?.clone()
    override fun toString() = "RestoreChallenge"
}

/** A new restore key, as Credential Manager made it. */
class RestoreRegistration(val challengeID: String, val credential: ByteArray, val clientData: ByteArray, val attestation: ByteArray) {
    override fun toString() = "RestoreRegistration"
}

/** What a restore key has signed. */
class RestoreAssertion(val challengeID: String, val credential: ByteArray, val clientData: ByteArray, val authenticatorData: ByteArray, val signature: ByteArray, val user: ByteArray) {
    override fun toString() = "RestoreAssertion"
}

/** A session that the server has just begun. */
class SignedIn(val token: SessionToken, val expiresAt: ULong, val account: ID16, val handle: String?) {
    override fun toString() = "SignedIn"
}

/**
 * Asks the server for the key of a restore, and can ask for nothing else (docs/plan/01, 2.3; 05, 2.1 and 4.3). Every call sends once and fails with a
 * [ServerError]. Every call may come from the main thread and leaves it by itself. A sign-in whose answer was lost is asked for anew from its beginning: the session that nobody received is bound to no device.
 */
interface RestoreKeyClient : AutoCloseable {
    suspend fun beginRegister(token: SessionToken): RestoreChallenge
    suspend fun finishRegister(token: SessionToken, key: RestoreRegistration)
    suspend fun beginSignIn(): RestoreChallenge
    suspend fun finishSignIn(answer: RestoreAssertion): SignedIn
}

/** It needs no store, no session and no services of the app: the process of a restore has none (docs/plan/01, 2.3). Whoever makes one closes it. */
fun restoreKeyClient(server: PlainServer, name: ClientName, log: MessagesLog, version: ThisVersion): RestoreKeyClient = RestoreKeys(PlainHttp.api(server, name), log, version)

internal class RestoreKeys(api: PlainApi, log: MessagesLog, version: ThisVersion) : RestoreKeyClient {
    private val calls = ServerCalls(api, log, version)

    override suspend fun beginRegister(token: SessionToken) = away { post("register/begin", token).read { challenge(it, it.data("user_id")) } }

    override suspend fun finishRegister(token: SessionToken, key: RestoreRegistration) = away {
        post("register/finish", token, "attestation_object" to text(key.attestation), "challenge_id" to JSONValue.Text(key.challengeID), "client_data_json" to text(key.clientData), "credential_id" to text(key.credential))
        Unit
    }

    override suspend fun beginSignIn() = away { post("sign-in/begin", null).read { challenge(it, null) } }

    override suspend fun finishSignIn(answer: RestoreAssertion) = away {
        post(
            "sign-in/finish", null, "authenticator_data" to text(answer.authenticatorData), "challenge_id" to JSONValue.Text(answer.challengeID), "client_data_json" to text(answer.clientData),
            "credential_id" to text(answer.credential), "signature" to text(answer.signature), "user_handle" to text(answer.user),
        ).read {
            val account = it.obj("account")
            SignedIn(SessionToken.of(it.string("session_token")) ?: throw ServerError.Unreadable(), it.int("session_expires_at"), account.id("id"), account.optional("handle", nullIsAbsent = true, account::string))
        }
    }

    /** The making and the reading of the JSON too. */
    private suspend fun <T> away(body: suspend () -> T): T = withContext(Dispatchers.Default) { body() }

    private suspend fun post(route: String, token: SessionToken?, vararg members: Pair<String, JSONValue>): ApiAnswer =
        calls.send(ApiCall("POST", "/v1/auth/restore/$route", token?.text, JSONValue.Object(members.map { (name, value) -> JSONValue.Member(name, value) }).serialized()))

    private fun challenge(o: JSONObjectReader, user: ByteArray?) = RestoreChallenge(o.string("challenge_id"), o.data("challenge"), o.string("rp_id"), user)
    private fun text(bytes: ByteArray) = JSONValue.Text(Base64URL.encode(bytes))

    override fun close() = calls.close()
}
