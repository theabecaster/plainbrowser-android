package com.plainbrowser.platform.android

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Whether the links of other apps open in Plain. */
enum class BrowserRole {
    Held,

    /** Another browser has it, or none, and Plain can be chosen. */
    Open,

    /** This phone, or whoever manages it, lets nobody choose. */
    Unavailable,
}

/**
 * Plain as the phone's browser. The app has one. Android can be asked at any time and tells of no change, so each return to a window
 * reads it again.
 */
class DefaultBrowser internal constructor(private val read: () -> BrowserRole, background: CoroutineDispatcher = Dispatchers.IO) {
    constructor(context: Context) : this({ context.browserRole() })

    /** One read after another: the last one's answer stays. */
    private val turn = background.limitedParallelism(1)
    private val state = MutableStateFlow<BrowserRole?>(null)

    /** Null until the first [refresh]. */
    val role: StateFlow<BrowserRole?> = state.asStateFlow()

    /** For a start, which needs it before its first frame. A newer answer stays. Not on the main thread. */
    fun readEarly() { if (state.value == null) state.compareAndSet(null, Signposter.interval(Signposts.defaultBrowserCheck) { read() }) }

    suspend fun refresh(): BrowserRole = withContext(turn) {
        Signposter.interval(Signposts.defaultBrowserCheck) { read() }.also { state.value = it }
    }
}

private val Context.roles get() = getSystemService(RoleManager::class.java)

private fun Context.browserRole(): BrowserRole = when {
    !roles.isRoleAvailable(RoleManager.ROLE_BROWSER) -> BrowserRole.Unavailable
    roles.isRoleHeld(RoleManager.ROLE_BROWSER) -> BrowserRole.Held
    else -> BrowserRole.Open
}

/** Android's own question. Its result says only yes or not yes: a question that Android did not show looks like a no. */
fun browserRoleQuestion(context: Context): Intent = context.roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
