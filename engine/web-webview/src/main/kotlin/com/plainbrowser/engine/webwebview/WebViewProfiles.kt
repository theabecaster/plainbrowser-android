package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.webkit.CookieManagerCompat
import androidx.webkit.Profile
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.profileWipeTimeout
import com.plainbrowser.engine.web.EngineProfile
import com.plainbrowser.engine.web.EngineProfiles
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.placeOfMark
import com.plainbrowser.engine.web.wipeInPasses
import java.io.File
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** The one file that asks the engine for a profile, and gives one to a view (`sourceRules`; docs/plan/02, 2.5). Main thread, once the engine has started. */
@SuppressLint("RequiresFeature")
internal class WebViewProfiles(private val access: EngineAccess, private val rules: (isPrivate: Boolean) -> PageRules, private val folder: () -> File) : EngineProfiles {
    override fun names() = access.profiles().allProfileNames.filterTo(LinkedHashSet()) { it != Profile.DEFAULT_PROFILE_NAME }

    /**
     * Its workers have the rules from the first moment on: an earlier launch may have left some. Whether it is a private session's is known only once a view gets it ([give]). Until then nobody
     * can have chosen anything in it.
     */
    override fun make(name: String): EngineProfile =
        Of(access.profiles().getOrCreateProfile(name).also { if (name !in guarded) guard(it, name, isPrivate = false) }, access.supports(WebViewFeature.GET_COOKIE_INFO))

    /** Whose rules the workers of each profile have. */
    private val guarded = HashMap<String, Boolean>()

    private fun guard(profile: Profile, name: String, isPrivate: Boolean) {
        if (guarded.put(name, isPrivate) != isPrivate) profile.serviceWorkerController.setServiceWorkerClient(WebViewWorkers(rules(isPrivate)))
    }

    /** Before anything else is done with [view]. The engine takes no name that it does not know. */
    fun give(view: WebView, name: String, isPrivate: Boolean) {
        access.profiles().getProfile(name)?.let { guard(it, name, isPrivate) }
        WebViewCompat.setProfile(view, name)
    }

    /** It throws for a profile that this process has loaded. */
    override fun delete(name: String) = try { access.profiles().deleteProfile(name) } catch (_: IllegalStateException) { false }

    /** Only before the engine has started. `Preferences` holds nothing that a person would miss, and the engine makes a new one. */
    override suspend fun forgetSites(listed: Set<String>?) = beside {
        if (access.first != null || listed != null && namesOnDisk().orEmpty().containsAll(listed)) return@beside
        folder().listFiles().orEmpty().filter { it.name.startsWith("Profile ") }.forEach { val _ = it.resolve("Preferences").delete() }
    }

    /** The list on the disk. Null unless it can be read to its end: a part of a list never counts as one. */
    private fun namesOnDisk(): Set<String>? = try {
        val text = JSONTokener(folder().resolve("pref_store").readText())
        val list = (text.nextValue() as? JSONObject)?.takeIf { text.nextClean() == NOTHING }?.getJSONObject("profile")?.getJSONArray("list")
        list?.let { all -> (0 until all.length()).mapTo(HashSet()) { n -> all.getJSONObject(n).run { getString("name").also { val _ = getString("path") } } } }
    } catch (_: IOException) { null } catch (_: JSONException) { null }

    private class Of(private val profile: Profile, private val tellsMore: Boolean) : EngineProfile {
        private val cookies = profile.cookieManager

        /** Off the main thread: it waits until the engine has read the cookies from the disk. */
        override suspend fun marks() = beside { read().filterNotNull() }

        private fun read(): List<String?> {
            val all = cookies.getCookie(PLACE)?.split("; ").orEmpty()
            return NAMES.map { name -> all.firstOrNull { it.startsWith("$name=") }?.removePrefix("$name=") }
        }

        override suspend fun markSince(mark: String) = beside { read().zip(since()).mapNotNull { (one, at) -> at.takeIf { one == mark } } }

        /** For each place. The engine tells when a cookie ends, and each gets the same time. */
        private fun since(): List<Long?> {
            val all = if (tellsMore) CookieManagerCompat.getCookieInfo(cookies, PLACE).map { it.split("; ") } else emptyList()
            return NAMES.map { name -> all.firstOrNull { it.first().startsWith("$name=") }?.let(::endOf)?.minus(LIFE * 1000L) }
        }

        private fun endOf(cookie: List<String>): Long? = try {
            cookie.firstOrNull { it.startsWith("expires=") }?.let { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(it.removePrefix("expires="))).toEpochMilli() }
        } catch (_: DateTimeException) {
            null
        }

        override suspend fun putMark(mark: String): Boolean {
            val place = beside { placeOfMark(read(), since(), System.currentTimeMillis()) }
            val isTaken = withTimeoutOrNull(FixedChoices.profileWipeTimeout) {
                suspendCancellableCoroutine { on -> cookies.setCookie(PLACE, "${NAMES[place]}=$mark; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=$LIFE") { if (on.isActive) on.resume(it) } }
            }
            return isTaken == true && beside {
                cookies.flush()
                read()[place] == mark
            }
        }

        override suspend fun write() = beside { cookies.flush() }

        override suspend fun wipe() = wipeInPasses(hasCookies = { beside { cookies.hasCookies() } }) {
            suspendCancellableCoroutine { on -> WebStorageCompat.deleteBrowsingData(profile.webStorage) { if (on.isActive) on.resume(Unit) } }
        }
    }

    companion object {
        private val others = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Such a call cannot be ended when the engine hangs, but whoever waits for it can go on. */
        private suspend fun <T> beside(act: () -> T): T = others.async { act() }.await()

        /** No connection ever carries it: `.invalid` is given to nobody (RFC 2606), and it is for a secure one alone. */
        const val PLACE = "https://profile.invalid/"
        val NAMES = listOf("plain", "plain2", "plain3")
        /** The longest that the engine keeps one, in seconds: 400 days. */
        private const val LIFE = 34_560_000

        /** What a reader of JSON says at the end of a text. */
        private const val NOTHING = '\u0000'
    }
}
