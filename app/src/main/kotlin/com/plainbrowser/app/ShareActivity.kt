package com.plainbrowser.app

import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.SharedInput
import com.plainbrowser.core.browsercore.SharedPage
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.ShareAnswer
import com.plainbrowser.core.storage.ShareListAnswer
import com.plainbrowser.core.storage.SharePlace
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetForm
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.feature.sheets.ShareCard
import com.plainbrowser.ui.feature.sheets.shareCard
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plain in another app's share sheet: a card over that app, without a window of Plain's, without its engine and without a place in Recents (docs/plan/03, 2.8
 * item 11). One card at a time: the next share takes its place. It saves only what the person taps (docs/plan/04, D15).
 */
class ShareActivity : ComponentActivity() {
    private val services get() = (application as PlainApplication).services
    private val scope = MainScope()
    internal val card = ShareCard()
    internal lateinit var sheet: PlainSheet
    /** Null: nothing that can be kept. */
    private var kept: Kept? = null
    /** The reading, the saving or the wait before the card goes: what this share is at. */
    private var work: Job? = null
    private var opening = Interval.None

    /** One share: a page, or a list of addresses. */
    private class Kept(val share: String, val at: Instant, val page: SharedPage?, val urls: List<String>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The card comes by itself; Android would move the dimmed app with it.
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        setRecentsScreenshotEnabled(false)
        opening = Signposter.begin(Signposts.messagesShareOpen)
        val name = applicationInfo.loadLabel(packageManager).toString()
        sheet = PlainSheet(this, shareCard(this, name, card, ::save) { val _ = sheet.askToClose() }, listOf(SheetStop.Fitted), name, SheetForm.Share)
        setContentView(sheet)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(enabled = true) {
            override fun handleOnBackPressed() { if (!sheet.askToClose() && !sheet.isOpen) leave() }
            override fun handleOnBackProgressed(backEvent: BackEventCompat) = sheet.backHeld(backEvent.progress)
            override fun handleOnBackCancelled() = sheet.backCancelled()
        })
        take(intent, savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The card before it had just ended, and Android gives this one to nobody else.
        if (isFinishing) {
            val (title, text) = words(intent)
            return startActivity(
                Intent(Intent.ACTION_SEND, null, this, ShareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text),
            )
        }
        setIntent(intent)
        sheet.closed = null
        sheet.end()
        forget()
        take(intent, null)
    }

    /** @param state what this share had before its screen was made anew; it is empty if Android made it anew before the share was read */
    private fun take(intent: Intent, state: Bundle?) {
        val before = WindowState.readShare(state)
        val counted = before?.counted
        work?.cancel()
        kept = null
        card.canSave = false
        card.isSaving = false
        card.failure = null
        card.counted = counted
        card.saved = before?.saved
        sheet.canClose = true
        val now = before?.at ?: Clock.System.now()
        val (title, text) = words(intent)
        work = scope.launch {
            val share = before?.id ?: UUID.randomUUID().toString()
            val (input, found) = withContext(Dispatchers.Default) {
                val input = SharedInput.of(title, text)
                input to when (input) {
                    is SharedInput.Link -> SharedPage.of(input.url, input.title, now, share)?.let { Kept(share, now, it, emptyList()) }
                    is SharedInput.Links -> Kept(share, now, null, input.urls)
                    else -> null
                }
            }
            kept = found
            if (found != null) services.shareSaves.restore(share, before?.stored.orEmpty())
            if (found != null && counted != null) services.shareSaves.restoreList(share, counted)
            card.input = input
            card.canSave = found != null
            sheet.closed = ::leave
            sheet.open()
            // Now that the card is on its way: a tap finds the database open.
            sheet.postOnAnimation {
                Signposter.end(Signposts.messagesShareOpen, opening)
                opening = Interval.None
                services.startCore()
            }
            if (card.saved != null) hold()
        }
    }

    /** Another app's extras may hold what no class of ours can read. */
    private fun words(intent: Intent): Pair<String?, String?> = try {
        if (intent.action != Intent.ACTION_SEND) null to null
        else (intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE))?.toString() to intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
    } catch (_: RuntimeException) { null to null }

    private fun save(place: SharePlace) {
        val kept = kept ?: return
        if (card.isSaving || card.saved != null || !sheet.isOpen) return
        card.isSaving = true
        card.failure = null
        sheet.canClose = false
        work = scope.launch {
            val (answer, counted) = kept.page?.let { ShareListAnswer(services.saveShared(it, place), null) } ?: services.saveSharedList(kept.share, kept.urls)
            // Another share has taken the card, or the card is gone: the page is kept, and nothing is said on it.
            ensureActive()
            card.isSaving = false
            sheet.canClose = true
            if (answer == ShareAnswer.Added) {
                card.counted = counted
                card.saved = place
                Haptics.play(HapticKind.Success)
                hold()
            } else {
                card.failure = answer
                Haptics.play(HapticKind.Failed)
            }
        }
    }

    private suspend fun hold() {
        val listens = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        val isLonger = card.counted?.let { it.added < kept?.urls.orEmpty().size } ?: false
        delay(if (listens || isLonger) HOLD_LONG else HOLD)
        sheet.close()
    }

    /** The person goes to another app or home. Nobody would find a card again that is in no list. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leave()
    }

    private fun leave() {
        forget()
        finishAndRemoveTask()
    }

    /** What is being saved is finished, and may still note where. */
    private fun forget() {
        val share = kept?.share ?: return
        val saves = services.shareSaves
        val saving = work?.takeIf { card.isSaving } ?: return saves.forget(share)
        val _ = saving.invokeOnCompletion { saves.forget(share) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val kept = kept ?: return
        val saves = services.shareSaves
        WindowState.write(SavedShare(kept.share, kept.at, saves.stored(kept.share), saves.storedList(kept.share), card.saved), outState)
    }

    override fun onDestroy() {
        // Before the sheet goes with its window, which would count as closed.
        sheet.closed = null
        scope.cancel()
        super.onDestroy()
    }

    internal companion object {
        /** ShareChoices.savedHoldMs and doneHoldVoiceOverMs: four words read at a glance, or heard in full. A list's second sentence takes the longer one too. */
        val HOLD: Duration = 1500.milliseconds
        val HOLD_LONG: Duration = 4500.milliseconds
    }
}
