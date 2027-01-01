package com.plainbrowser.app

import android.content.Context
import android.content.Intent
import android.util.Log
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.ClientName
import com.plainbrowser.core.http.CommentsRoute
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.platform.android.HeldReceiver
import com.plainbrowser.platform.android.Keeping
import java.io.File
import java.net.Socket
import java.net.URI
import java.util.concurrent.CompletableFuture
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.time.Duration.Companion.seconds

/**
 * One caller of each kind, good and bad, to prove the traffic session on (`scripts/traffic-session.py --fixture`; docs/plan/01, C5.3). The session names
 * the deeds; the app does them one after the other and says "fixture done", or what went wrong.
 */
class TrafficFixture : HeldReceiver() {
    override suspend fun receive(app: Context, intent: Intent, keeping: Keeping) {
        val said = runCatching { for (deed in given(intent, "do").split(' ')) act(deed) { given(intent, it) } }
            .fold({ "done" }, { "${it.javaClass.simpleName}: ${it.message}" })
        Log.i("PlainFixture", "fixture $said")
    }

    override suspend fun tooLate(app: Context, intent: Intent) { Log.i("PlainFixture", "fixture too late") }

    private fun given(intent: Intent, name: String) = checkNotNull(intent.getStringExtra(name)) { "no $name" }

    private fun act(deed: String, given: (String) -> String) {
        val site = given("site")
        when (deed) {
            "nothing" -> Unit
            "api" -> PlainHttp.api(plainServer(), name).use { api ->
                val signedIn = wait { api.send(ApiCall("POST", "/v1/auth/dev", body = """{"secret":"${given("secret")}","name":"traffic_fixture"}""".toByteArray())) }
                check(signedIn.status in 200..201) { "sign-in: ${signedIn.status}" }
                val token = checkNotNull(Regex(""""session_token"\s*:\s*"([^"]+)"""").find(signedIn.body.decodeToString())) { "no session" }.groupValues[1]
                val account = wait { api.send(ApiCall("GET", "/v1/account", token = token)) }
                check(account.status == 200) { "account: ${account.status}" }
            }
            // "upload": the other half of the part never happens.
            "transfer", "upload" -> PlainHttp.transfer(plainServer()).use { files ->
                val sent = File.createTempFile("sent", null).apply { writeBytes(FILE) }
                val back = File.createTempFile("back", null)
                try {
                    val up = wait { files.upload(given("put"), "PUT", listOf("Content-Length" to "${FILE.size}", "x-amz-checksum-sha256" to given("sum")), sent) }
                    check(up.status == 200) { "upload: ${up.status}" }
                    if (deed == "upload") return
                    val down = wait { files.download(given("get"), FILE.size, back) }
                    check(down.status == 200 && back.readBytes().contentEquals(FILE)) { "download: ${down.status}, ${back.length()} bytes" }
                } finally {
                    sent.delete()
                    back.delete()
                }
            }
            "comments" -> PlainHttp.commentsRead(plainServer(), name).use { comments ->
                val answer = wait { comments.read(CommentsRoute.READ, "{}".toByteArray()) }
                check(answer.status in 200..499) { "comments: ${answer.status}" }
            }
            "icon" -> checkNotNull(wait { PlainHttp.favicon().icon(ClientGroup.Profile("fixture"), "$site/icon.png", "$site/page") }) { "no icon" }
            "file" -> file(ClientGroup.Profile("fixture"), site)
            "private" -> file(ClientGroup.Private("fixture"), site)
            // Past every client of Plain: the log cannot know of these two, so the servers' counts have to.
            "cookie" -> URI(site).let { at ->
                Socket(at.host, at.port).use {
                    it.getOutputStream().write(listOf("GET /icon.png HTTP/1.1", "Host: ${at.host}", "Cookie: a=b", "Connection: close", "", "").joinToString("\r\n").toByteArray())
                    check(it.getInputStream().readBytes().isNotEmpty())
                }
            }
            "trap" -> Socket("127.0.0.1", given("trap").toInt()).close()
            else -> error("no such deed: $deed")
        }
    }

    private fun file(group: ClientGroup, site: String) {
        val source = WebSource("$site/page", "fixture", cookies = { _, _ -> "a=b" })
        val got = wait { PlainHttp.webContent().fetch(group, "$site/file.bin", source, 10.seconds) { it.bytes(FILE.size) } }
        check(got.contentEquals(FILE)) { "another file came" }
    }

    private fun <T> wait(block: suspend () -> T): T {
        val done = CompletableFuture<T>()
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result -> result.fold(done::complete, done::completeExceptionally) })
        return done.get()
    }

    private companion object {
        val name = ClientName(1, 1)
        /** As scripts/lib/traffic_front.py serves it. */
        val FILE = ByteArray(256 * 64) { it.toByte() }
    }
}
