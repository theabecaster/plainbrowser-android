package com.plainbrowser.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.plainbrowser.core.browsercore.BackHold
import com.plainbrowser.core.browsercore.BackRules
import com.plainbrowser.core.browsercore.BackState
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.CloseOthersWording
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.FaviconRules
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.HistoryReach
import com.plainbrowser.core.browsercore.KeyHandOff
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds
import com.plainbrowser.core.browsercore.LinkTracking
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageCondition
import com.plainbrowser.core.browsercore.PageFacts
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PagePopups
import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PermissionSite
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.PrivacyReportSite
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.RecentsPicture
import com.plainbrowser.core.browsercore.RetryWatch
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.SplashKey
import com.plainbrowser.core.browsercore.StartMaking
import com.plainbrowser.core.browsercore.StartShortcut
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.TabWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowValues
import com.plainbrowser.core.browsercore.appLanguage
import com.plainbrowser.core.browsercore.canReopen
import com.plainbrowser.core.browsercore.chromeState
import com.plainbrowser.core.browsercore.openerOf
import com.plainbrowser.core.browsercore.PrivateLock
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.OpenIntervals
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AddressBarCandidates
import com.plainbrowser.core.storage.addressBarCandidates
import com.plainbrowser.core.storage.readAddressSearchAhead
import com.plainbrowser.engine.web.Download
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineTrouble
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageSecurity
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.WindowEngines
import com.plainbrowser.platform.android.AccessNotice
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.Clips
import com.plainbrowser.platform.android.ClosedNetwork
import com.plainbrowser.platform.android.SystemAccess
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.browserRoleQuestion
import com.plainbrowser.platform.android.mayUseLocalNetwork
import com.plainbrowser.platform.android.permissions
import com.plainbrowser.platform.android.whileStarted
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.PlainWindow
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.withPrivateLook
import com.plainbrowser.ui.feature.sheets.PageListActions
import com.plainbrowser.ui.feature.sheets.PageTrackersReport
import com.plainbrowser.ui.feature.sheets.SettingsActions
import com.plainbrowser.ui.feature.sheets.downloadsSheet
import com.plainbrowser.ui.feature.sheets.favoritesSheet
import com.plainbrowser.ui.feature.sheets.historySheet
import com.plainbrowser.ui.feature.sheets.privacyReportSheet
import com.plainbrowser.ui.feature.sheets.readingListSheet
import com.plainbrowser.ui.feature.sheets.settingsSheet
import com.plainbrowser.ui.shell.BrowserActions
import com.plainbrowser.ui.shell.BrowserScreen
import com.plainbrowser.ui.shell.DOWNLOADS_SHEET
import com.plainbrowser.ui.shell.DictationNotice
import com.plainbrowser.ui.shell.DidYouMeanView
import com.plainbrowser.ui.shell.FAVORITES_SHEET
import com.plainbrowser.ui.shell.FeatureSheet
import com.plainbrowser.ui.shell.FeatureSheets
import com.plainbrowser.ui.shell.FieldDictation
import com.plainbrowser.ui.shell.HISTORY_SHEET
import com.plainbrowser.ui.shell.PRIVACY_REPORT_SHEET
import com.plainbrowser.ui.shell.PageArea
import com.plainbrowser.ui.shell.PagePrompts
import com.plainbrowser.ui.shell.READING_LIST_SHEET
import com.plainbrowser.ui.shell.PageStateView
import com.plainbrowser.ui.shell.PageStep
import com.plainbrowser.ui.shell.SETTINGS_SHEET
import com.plainbrowser.ui.shell.SearchDrawings
import com.plainbrowser.ui.shell.SheetPlace
import com.plainbrowser.ui.shell.StartPage
import com.plainbrowser.ui.shell.TabCloses
import com.plainbrowser.ui.shell.WindowReader
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * One window of Plain (docs/plan/01, 2.3). It holds nothing that has to outlive it: its tabs are `AppTabs`', what it shows besides is [WindowRegistry]'s
 * memory, and Android gets what [WindowState] writes.
 *
 * Before its first frame it makes no Compose, no engine and no service, and reads no file but the small one that says what this frame shows ([LaunchScreen]), on
 * another thread.
 */
class BrowserActivity : ComponentActivity(), OpenWindow, PlainWindow {
    private val services get() = (application as PlainApplication).services
    private val windows get() = services.windows
    private val keys = KeyHandOff { act -> window.decorView.post(act) }
    /** The commit of a frame is told on any thread, and only once the frame has gone to the display. */
    private val picture = RecentsPicture(::setRecentsScreenshotEnabled) { act ->
        val decor = window.decorView
        decor.viewTreeObserver.registerFrameCommitCallback { decor.post(act) }
    }
    private val privateCover = PrivateCover(this, { showsPrivateTabs && services.privateLock.isLocked }, ::askOwner, ::leavePrivate, ::coverChanged)
    private var kept: PersistableBundle? = null
    private var isEndedByApp = false
    private var isPrivate = false
    private lateinit var screen: BrowserScreen
    /** The colour of its paper. */
    private var ground = 0

    /** Null: it is over, or the window came with a command. */
    internal var launch: LaunchScreen<Bitmap>? = null
        private set
    /** Null: this window has none, or it is gone. */
    internal var splash: LaunchSplash? = null
        private set
    /** What keeps a launch's keyboard down. */
    internal val keyboardHolds = LaunchKeyboardHolds()
    /** What the splash makes a little larger as it opens. */
    internal val shownScreen: View get() = screen

    /** It was made for a command, so the field stays closed. */
    private var comesWithCommand = false
    /** The last tab's picture may still be shown. */
    private var awaitsPage = false

    /** From the first frame on. */
    internal var engines: WindowEngines? = null
        private set

    /** Which window of the store this is. */
    lateinit var id: WindowID
        private set
    override val firstFrame = FirstFrame()
    override lateinit var values: WindowValues
        private set

    private val hold = BackHold()
    private val back = object : OnBackPressedCallback(enabled = false) {

        override fun handleOnBackStarted(backEvent: BackEventCompat) = hold.begin(backState)
        override fun handleOnBackProgressed(backEvent: BackEventCompat) = if (hold.isOn && splash?.isOn != true) screen.backHeld(backEvent.progress) else Unit
        override fun handleOnBackCancelled() {
            if (hold.cancel()) screen.backCancelled()
        }

        override fun handleOnBackPressed() {
            if (hold.release(backState) == null) return
            if (splash?.end() == true) return
            if (gallery.isOpen) gallery.back() else if (!screen.back()) this@BrowserActivity.goBack()
        }
    }

    /** Up to Android 16 only for a window that Plain opened itself: one from the launcher has no [persistent] there (docs/plan/03, 2.3 item 6). */
    override fun onCreate(state: Bundle?, persistent: PersistableBundle?) {
        kept = persistent
        super.onCreate(state, persistent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val saved = WindowState.read(savedInstanceState) ?: WindowState.read(kept)
        // Not [kept]: from Android 17 on a new start of the launcher's window gets it too, and then a test would not have its store emptied.
        TestLaunch.begin(this, restored = savedInstanceState != null)
        super.onCreate(savedInstanceState)
        bars.fit()
        fadeStartPicture { splash?.bareBy }
        noteLook()
        val claimed = windows.created(this, saved)
        services.windowMade(taskId)
        id = claimed.id
        // What the Activity before this one asked and got no answer to.
        services.phoneQuestions.open(id).forEach { val _ = phoneQuestion(it) }
        services.pickedFiles.open(id).forEach { val _ = otherApp(it) }
        val copy = CommandCopy.read(intent, isRestored = savedInstanceState != null || kept != null)
        comesWithCommand = windows.commands.awaits(copy)
        launch = services.launches.of(id, claimed.kept, claimed.isPrivate, comesWithCommand)
        // With the stored tabs there, the window's mode is known.
        val isCoal = launch?.isCoal == true && !windows.isLoaded
        if (isCoal) windows.beganCoal(id)
        stored = launch?.hint
        show(isPrivate = claimed.isPrivate || isCoal)
        // Over the window's content, and before the search of this launch asks for the keyboard.
        splash = services.splashes.of(this, launch)
        splash?.let(::begin)
        launch?.let(::begin)
        // From the first frame on beside the fold. A phone without a hinge does not pay for the library before that frame: [begun] asks then.
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)) followFolds()
        onBackPressedDispatcher.addCallback(this, back)
        whileStarted(windows.flows.window(id), ::follow)
        // Another window of the profile closes a tab, or takes the last one back.
        whileStarted(windows.flows.recentlyClosed) { if (windows.store.canReopen(id) != state.hasClosed) showBars() }
        // Another window may take its tabs while nobody sees this one, and what it showed must not count as shown.
        lifecycleScope.launch { windows.flows.window(id).collect { if (it == null) showPages() } }
        // The pill names a search by the engine's own page.
        lifecycleScope.launch { services.settings.current.map { services.searchEngine }.distinctUntilChanged().drop(1).collect { showBars() } }
        windows.arrived(this, id, copy)
        watchFirstFrame()
    }

    /** By now the field has the text of before, and Android has given the keys back to the view that had them. */
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (comesWithCommand) screen.clear { }
    }

    override fun onStart() {
        super.onStart()
        // Before the first frame.
        services.privateLock.appReturns()
        isOnScreen = true
        hideFromOthers()
        services.windowStarted()
        services.freshStartIfAny?.cameBack()
        firstFrame.after(windows::cameToFront)
        services.prepareStates()
        engines?.isSeen = true
        tellSeen()
        firstFrame.after { screen.dictation?.look() }
        // Somebody may have been in the settings.
        localNetwork = null
        localNetworkMayHaveChanged()
        // A window that is saved forgets what waits for its sheet to go.
        watched?.reloadOwed()
        readSite(isAnew = true)
        ahead?.seen(true)
    }

    /** Also after a cover that went before it hid the window: then there is no [onStart]. */
    override fun onResume() {
        super.onResume()
        services.freshStartIfAny?.cameBack()
        privateCover.rule.resumed()
    }

    /** From its start to its stop. */
    private var isOnScreen = false

    override fun onPostResume() {
        super.onPostResume()
        isUp = true
        // First, for it frees the place of a question that is lost.
        isInFront(hasWindowFocus())
        services.windowsUp.came(id)
        services.downloadJobsIfAny?.windowCame()
    }

    private var isUp = false

    /** Resumed and with the keys. Android gives an answer before the one, and the other may come before or after it. */
    private fun isInFront(hasFocus: Boolean) {
        reminder.sightChanged()
        if (!hasFocus || !isUp) return
        tellReturn()
        askOwnerOnce()
        services.phoneQuestions.back(id)
        services.pickedFiles.back(id)
    }

    override fun onPause() {
        isUp = false
        // Before anything comes over the page.
        engines?.pauses()
        reminder.left()
        reminder.sightChanged()
        services.windowsUp.left(id)
        services.phoneQuestions.left(id)
        services.pickedFiles.left(id)
        privateCover.rule.paused()
        super.onPause()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        privateCover.rule.topmost(isTopResumedActivity)
        isTopmost = isTopResumedActivity
        if (::screen.isInitialized) screen.dictation?.inUse(isTopmost)
        if (!isTopResumedActivity) {
            reminder.left()
            return windows.unused(id)
        }
        if (windows.lastUsed != id) isWanted = true
        windows.used(id)
        tellWanted()
        // The settings may have stood beside Plain, and then there is no [onStart]. The page comes by itself if they allow it now.
        if (saysLocalNetwork) lookAtLocalNetwork(::localNetworkNow)
        readSite(isAnew = true)
        services.doorKeeper.windowInUse()
        firstFrame.after(::lookAtBrowserRole)
    }

    override fun onStop() {
        // Plain may play sound unseen, and must not listen there.
        screen.dictation?.stop()
        privateCover.rule.stopped()
        look?.close()
        services.windowStopped(isReplaced = isChangingConfigurations)
        splash?.leave()
        services.splashes.left(this)
        isOnScreen = false
        // A window that is only made anew is not left.
        if (!isChangingConfigurations) leftForLock()
        windows.left()
        windows.store.launchRecord(id, windows.isLoaded, isPrivate, state, watched?.state?.value?.security == PageSecurity.NotSecure, Clock.System.now())?.let { services.launchRecords.left(id, it) }
        services.writeOwed()
        services.writeStates()
        engines?.leaves()
        engines?.isSeen = false
        services.windowsSeen.left(id)
        ahead?.seen(false)
        super.onStop()
        services.freshStartIfAny?.left()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        TestLaunch.begin(this, restored = false)
        val command = CommandCopy.read(intent, isRestored = false)
        // It closes the search in a moment: no keyboard for that long.
        if (command != null) screen.keepsKeyboardDown()
        val _ = splash?.end()
        windows.arrived(this, id, command)
    }

    // --- Commands from outside ---

    override val showsPrivate get() = isPrivate

    override fun comeForward() = startActivity(Intent(this, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))

    override val isSeen get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    @Suppress("DEPRECATION") // Nobody waits for a result. This one alone can be ended from here.
    override fun cover() {
        privateCover.rule.ourSheetOpens()
        startActivityForResult(
            Intent(this, CoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(FreshStart.COLOR, ground).putExtras(Bundle().apply { putBinder(FreshStart.LIFE, FreshStart.life) }), COVER,
        )
    }

    override fun uncover() = finishActivity(COVER)

    override suspend fun drawn() = suspendCancellableCoroutine { wait -> firstFrame.after { if (wait.isActive) wait.resume(Unit) } }

    override suspend fun clearScreen() {
        gallery.leave()
        clearOf { screen }
        // Not every command comes as an intent of this window.
        val _ = splash?.end()
    }

    /** 03 P3-16 puts the others on the screen. */
    override fun perform(command: PlainCommand) = TestIsolation.note("command ${command.signpostName}")

    // --- Its launch ---

    private fun begin(splash: LaunchSplash) {
        splashTurns()
        beforeFirstFrame { val _ = splash.decide() }
    }

    /** It is there from now on, or not: whose signs the status bar has, and what Back does. */
    internal fun splashTurns() {
        showSystemBars()
        backTurns()
    }

    /** The app is seen: what the splash held back comes. */
    internal fun splashOpens() {
        splashTurns()
        screen.release(LaunchKeyboardHolds.Hold.Splash)
    }

    internal fun splashGone() {
        splash = null
        backTurns()
    }

    /** The last moment before the frame. In the order of the calls. */
    private fun beforeFirstFrame(act: () -> Unit) {
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                act()
                return true
            }
        })
    }

    private fun begin(launch: LaunchScreen<Bitmap>) {
        if (launch.opensToSearch && !launch.hasOpenedSearch) openSearch(launch)
        if (launch.hint == null) return
        awaitsPage = true
        // The picture had all the time until here. Under a splash nobody waits for it.
        beforeFirstFrame {
            val wait = splash?.decide()?.pictureWait ?: FixedChoices.launchPictureWait
            launch.picture(wait) { picture -> runOnUiThread { showPicture(picture, fades = true) } }?.let { showPicture(it, fades = false) }
        }
        screen.pages.uncovered = ::dropPicture
    }

    /** The one way for a picture: the stored tabs may have said since that it is of another page. */
    private fun showPicture(picture: Bitmap, fades: Boolean) { if (awaitsPage) screen.showPicture(picture, fades) }

    private fun openSearch(launch: LaunchScreen<Bitmap>) = launch.search { screen.openFreshSearch(launch.keepsWords) }

    private fun dropPicture() {
        awaitsPage = false
        screen.hidePicture()
    }

    /** The stored tabs are read, or this start goes on without them. */
    private fun settle() {
        arePlacesReady = true
        screen.arePlacesReady = true
        // Coal ends now, also when no tab could be read and so none has said so.
        windows.nextScreen(windows.store.window(id), isPrivate, values)?.let(::change)
        search.storeChanged()
        // Read now, so that the next opening has it in its first frame.
        val _ = services.emptyField.of(windows.store.profileID(id))
        gallery.follow()
        settleLaunch()
    }

    private fun settleLaunch() {
        val launch = launch?.takeIf { !isLaunchSettled } ?: return
        isLaunchSettled = true
        services.launches.ended(id)
        stored = null
        if (windows.store.selectedTabID(id) == null) windows.store.seenLast(id)?.let(windows.store::select)
        showBars()
        // No page is there, or private tabs were and are not any more.
        if (!launch.opensToSearch && !(if (launch.isCoal) state.isPrivate else state.hasPage)) openSearch(launch)
        if (!launch.isOf(windows.store.selectedTabID(id))) dropPicture()
        launch.settled()
    }

    private val firstKey = SplashKey()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Below 0 is an accent that waits for its letter; Return and Tab are below a space.
        val isText = (event.unicodeChar < 0 || event.unicodeChar >= ' '.code) && screen.isFieldFocused
        val isOurs = !event.isSystem && firstKey.takes(event.keyCode, event.action == KeyEvent.ACTION_DOWN, isText) { splash?.takeIf { it.isOn }?.end() == true }
        return isOurs || super.dispatchKeyEvent(event)
    }

    private fun tellKeys() { launch?.keys(hasWindowFocus() && screen.isFieldFocused) }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> engines?.hasFinger = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> engines?.hasFinger = false
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) onceFocused?.also { onceFocused = null }?.invoke()
        privateCover.windowFocus(hasFocus)
        // Beside another window it goes on.
        if (!hasFocus && !isInMultiWindowMode) look?.gone()
        if (!hasFocus) questionWatch?.losesFocus()
        isInFront(hasFocus)
        if (!hasFocus) reminder.question.losesFocus() else screen.windowFocused()
        tellKeys()
    }

    /** Of the splash. Not a listener at the window's root, which Android can keep after the window has ended. */
    internal var onceFocused: (() -> Unit)? = null

    // --- What it shows ---

    private fun show(isPrivate: Boolean) {
        if (::screen.isInitialized) screen.dictation?.close()
        this.isPrivate = isPrivate
        values = windows.memory.values(id, isPrivate)
        screen = BrowserScreen(withPrivateLook(isPrivate), values, firstFrame, keys, asked, windows.memory.folds(id), moreOfBuild(PageSheet), features)
        screen.arePlacesReady = arePlacesReady
        screen.coverChanged = {
            backTurns()
            look?.coversChanged()
        }
        screen.fieldFocusChanged = ::tellKeys
        screen.keyboardHolds = keyboardHolds
        screen.reminderSightChanged = reminder::sightChanged
        screen.source = search
        val shown = screen
        // It asks services of Android's. A window made anew knows at once what the phone can do.
        firstFrame.after {
            if (shown !== screen || isDestroyed) return@after
            val dictation = dictation(shown)
            // First: an answer may come at once, to a field that is open.
            shown.dictation = dictation
            dictation.inUse(isTopmost)
            dictation.look()
        }
        tellCover()
        screen.isUnderGallery = gallery.isOpen
        showBars()
        if (isPrivate) PageArea.showsPrivate(window)
        put(screen)
        hideFromOthers()
        if (engines != null) joinEngine()
        screen.signsChanged = {
            isStatusDark = it
            showSystemBars()
        }
        screen.footSignsChanged = {
            isFootDark = it
            showSystemBars()
        }
        screen.followLook { look ->
            ground = Paper.flat(look)
            window.setBackgroundDrawable(ColorDrawable(ground))
        }
    }

    /** In the place of the one before. A gallery that is there stays over it. */
    private fun put(screen: BrowserScreen) {
        if (!gallery.isThere) return setContentView(screen)
        val root = findViewById<ViewGroup>(android.R.id.content)
        root.removeViewAt(0)
        root.addView(screen, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** The page's ground lies under both bars. The gallery is dark under both, and a splash has its own. */
    private var isFootDark = false
    private var isStatusDark = false
    private fun showSystemBars() {
        val splash = splash?.signsAreLight
        val isCovered = privateCover.isUp
        val status = if (isCovered || splash ?: (isStatusDark || gallery.isOpen)) 0 else APPEARANCE_LIGHT_STATUS_BARS
        val navigation = if (isCovered || splash ?: (isFootDark || gallery.isOpen)) 0 else APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(status or navigation, APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    /** In the list of downloads. */
    private var showsPrivateFile = false
        set(value) {
            if (field == value) return
            field = value
            if (!isDestroyed) hideFromOthers()
        }

    /** As a page or as cards: what the lock is for. */
    private val showsPrivateTabs get() = isPrivate || gallery.showsPrivateTabs

    /** Neither Recents nor another window sees a private tab, be it the page or a card. */
    private fun hideFromOthers() {
        val showsTabs = showsPrivateTabs
        // A list with a private file is hidden from Recents too, but it is no private tab: the lock takes that row away and leaves the window usable.
        val hides = showsTabs || showsPrivateFile
        picture.shows(hides)
        if (isOnScreen) services.privateLock.window(id, showsTabs)
        privateCover.follow(hides)
        if (privateCover.isLocked) askOwnerOnce() else hasAskedOwner = false
        // What was chosen for a private page goes with it.
        if (!showsTabs) services.behindLock.left(id)
        backTurns()
    }

    // --- The lock of the private tabs ---

    /** The locked screen asks by itself once for each time that it comes. */
    private var hasAskedOwner = false

    private fun leftForLock() {
        hasAskedOwner = false
        departures++
        tellReturn()
        services.privateLock.window(id, showsPrivate = false)
        if (windows.allLive.none { it.isSeen }) services.privateLock.appLeft()
        privateCover.look(moves = false)
    }

    override fun lockChanged() {
        if (privateCover.isLocked) {
            // First the cover: nothing of the page is seen as it goes.
            privateCover.look(moves = true)
            if (isPrivate) screen.endTyping()
            showPages()
            askOwnerOnce()
        } else {
            hasAskedOwner = false
            showPages()
            privateCover.look(moves = true)
        }
        privateCover.isAsking(services.privateLock.isUnlocking)
        backTurns()
    }

    /** After this turn, so that the locked screen is drawn before the system's question comes. */
    private fun askOwnerOnce() {
        if (!FixedChoices.privateUnlockAsksByItself || hasAskedOwner || !privateCover.isLocked || !canAskOwner) return
        hasAskedOwner = true
        window.decorView.post { if (privateCover.isLocked && canAskOwner) askOwner() else hasAskedOwner = false }
    }

    private val canAskOwner get() = isUp && hasWindowFocus()

    private fun askOwner() {
        if (services.privateLock.isUnlocking) return
        Signposter.event(Signposts.privateLock)
        lifecycleScope.launch {
            privateCover.isAsking(true)
            services.unlocksIn = id
            val outcome = services.privateLock.unlock()
            privateCover.isAsking(services.privateLock.isUnlocking)
            if (outcome == PrivateLock.Outcome.Failed) Haptics.play(HapticKind.Failed)
        }
    }

    /**
     * The first line of every way from regular into private: true where private is locked. [act] runs once, after a yes and with the window in front again, if it
     * still shows the same tab and the same gallery. After anything else it is forgotten, and so is a second wish meanwhile.
     */
    private fun unlocksFirst(act: () -> Unit): Boolean {
        val lock = services.privateLock
        if (showsPrivateTabs || !lock.isLockedOnEntering()) return false
        if (lock.isUnlocking) return true
        val since = departures
        val tab = windows.store.selectedTabID(id)
        val opening = gallery.opening
        lifecycleScope.launch {
            services.unlocksIn = id
            val outcome = lock.unlock { isBack(since) && windows.store.selectedTabID(id) == tab && gallery.opening == opening }
            if (outcome == PrivateLock.Outcome.Unlocked) act()
        }
        return true
    }

    /** How often this window has left the screen. */
    private var departures = 0
    private var returning: CancellableContinuation<Unit>? = null

    /** Waits until the system's question has left the window. False: the window left instead. */
    private suspend fun isBack(since: Int): Boolean {
        while (!canAskOwner && departures == since) suspendCancellableCoroutine { returning = it }
        return departures == since
    }

    private fun tellReturn() {
        val waits = returning ?: return
        returning = null
        if (waits.isActive) waits.resume(Unit)
    }

    internal val privateTabs get() = windows.store.tabs(id, isPrivate = true).size

    private var leaving: Job? = null

    /** From the locked screen, with no unlock. */
    private fun leavePrivate() {
        // Keys and TalkBack reach the button while it fades.
        if (!privateCover.isLocked) return
        Signposter.event(Signposts.privateLock)
        services.behindLock.left(id)
        if (!isPrivate) return gallery.showRegular()
        // A second tap while a sheet still goes.
        if (leaving?.isActive == true) return
        leaving = lifecycleScope.launch {
            clearOf { screen }
            // A link from outside came meanwhile.
            if (!isPrivate) return@launch
            val store = windows.store
            val left = store.selectedTabID(id)?.takeIf { store.tabs[it]?.run { isPrivate && url == null } == true }
            GalleryTabs(id, isPrivate = false, closing) { store }.emptyOrNew()
            left?.let(store::close)
            // At once: its private cards would keep the locked screen up, with the keyboard over it.
            gallery.end()
            gallery.changed()
            follow(store.window(id))
            val _ = screen.focusField()
        }
    }

    private fun follow(now: TabWindow?) {
        windows.nextScreen(now, isPrivate, values)?.let(::change)
        // In the same turn: no frame shows the page under a search that is still to open.
        if (windows.isLoaded) settleLaunch()
        showPages()
        // It says how many tabs it hides.
        if (privateCover.isLocked) privateCover.look(moves = false)
    }

    private fun change(isPrivate: Boolean) {
        // The next screen is another mode's, or has other words: the picture is not of it.
        awaitsPage = false
        if (isPrivate != this.isPrivate) engines?.takePictures()
        val old = screen
        old.keep()
        // Its field may come back in the next one, as in another Activity.
        search.end()
        // Let go before the next screen is made: its tab may be of the other mode, and the watch would go on telling the old screen.
        watched = null
        unwatch()
        show(isPrivate)
        reminder.sightChanged()
        old.replaced()
    }

    // --- Its pages ---

    private fun joinEngine() {
        engines?.leave()
        engines = services.browser().pool.window(screen.pages).also {
            screen.pages.touched = it::touched
            screen.pages.pictureOf = { tab -> services.browser().pictures.cached(tab.id) }
            screen.pages.keyComes = it::releaseKeyHolders
            it.isSeen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        look?.close()
        look = PageLookOfWindow(services.looks, screen, { services.browser().pages.shownIn(windows.store.window(id)) }) {
            gallery.isOpen || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !hasWindowFocus() && !isInMultiWindowMode
        }
        said = null
        showPages()
    }

    /** From the engine's start on. */
    internal var look: PageLookOfWindow? = null
        private set

    /** Null, as nearly always: the engine works, or nobody knows yet. */
    private var trouble: EngineTrouble? = null
    /** Private tabs get no page in this process. */
    private var hasNoPrivate = false
    /** The store's page of the app that brings the engine, on a phone that has a store. */
    private var update: Intent? = null

    // --- What stands in the place of a page (BrowserViewController+Tab.swift: `updatePageState`) ---

    /** What this screen says now, and of which tab. */
    private var said: Pair<TabID?, Any>? = null
    private val retry = RetryWatch()
    /** The number of the last load that failed in the tab on screen. */
    private var failures = 0

    private fun showState(tab: EngineTab?) {
        val page = tab?.state?.value
        val failure = page?.failure
        if (failure != null) failures = failure.number
        val hasFailed = failure != null && !page.isLoading
        // Somebody has allowed it since, in Android's question, in the settings or for another tab: what they wanted comes by itself. Once: it may go on failing.
        if (hasFailed && failure.reason == LoadFailure.LocalNetwork && allowedTry != tab.id to failure.address && mayUseLocalNetwork(this)) {
            allowedTry = tab.id to failure.address
            return tryAgain(tab, failure)
        }
        if (retry.update(tab?.id, page?.isLoading == true, hasFailed, failures, failure?.address) && !screen.isSheetOpen) Haptics.play(HapticKind.Failed)
        val now = trouble?.let { null to it } ?: NoPrivate.takeIf { hasNoPrivate && tab?.isPrivate == true }?.let { null to it } ?: Crashed.takeIf { tab?.hasDied?.value == true }?.let { tab?.id to it } ?: Expired.takeIf { page?.isExpired == true }?.let { tab?.id to it } ?: failure?.let { tab.id to if (!hasFailed) Retried else if (isStopped(tab, it)) Stopped(it, state.canGoBack) else corrected(tab, it) ?: Failed(it, closedNetwork(it)) } ?: startContent()?.let { null to it }
        if (now == said) return
        said = now
        (now?.second as? AddressCorrections.Shown.Offer)?.let { return screen.pages.offer(offer(it)) }
        (now?.second as? StartPage.Content)?.let {
            screen.pages.start(it, { val _ = screen.focusField() }, ::pressed)
            return screen.startChanged()
        }
        screen.pages.say(when (val why = now?.second) {
            is EngineTrouble -> troubleState(why)
            is Failed if why.failure.reason == LoadFailure.LocalNetwork -> localNetworkState(why.failure)
            is Failed -> {
                val reload = PageStateView.State.Button(getString(Words.string.s_reload_bdc090ec)) { tryAgain(tab!!, why.failure) }
                if (why.closed == null) PageStateView.State(getString(why.failure.reason.words), reload)
                else PageStateView.State(getString(why.closed), PageStateView.State.Button(getString(Words.string.s_open_settings_3f940108), ::openOwnSettings), reload)
            }
            is Stopped -> stoppedState(tab!!, why)
            // The engine's own error page is still there until the next one comes, and its words are not Plain's.
            Retried -> PageStateView.State("", null)
            Crashed -> PageStateView.State(getString(Words.string.s_this_page_stopped_working_2ffc768d), PageStateView.State.Button(getString(Words.string.s_reload_bdc090ec)) {
                Signposter.event(Signposts.pageStateAction, StateAction.ReloadAfterCrash)
                tab?.reload()
            })
            Expired -> PageStateView.State(
                getString(Words.string.s_page_expired_0fe8e96d), PageStateView.State.Button(getString(Words.string.s_back_76900f1b), ::goBack).takeIf { page?.canGoBack == true },
            )
            NoPrivate -> PageStateView.State(getString(Words.string.s_engine_noprivatetabs_7442d63e), null)
            else -> null
        })
    }

    /** Null: the tab has a page, or one is on its way. */
    private fun startContent(): StartPage.Content? {
        val rules = ControlRules(state)
        if (!rules.isStart) return null
        val store = windows.store
        return StartPage.Content(store.profile(store.profileID(id))?.name?.takeIf { !isPrivate && store.profiles.size > 1 }, rules.startShortcuts)
    }

    private fun pressed(shortcut: StartShortcut) = when (shortcut) {
        StartShortcut.PrivateTab -> newTab(isPrivate = true)
        StartShortcut.RegularTab -> newTab(isPrivate = false)
        StartShortcut.ReopenClosedTab -> asked.reopenClosedTab()
        StartShortcut.ArchivedTabs, StartShortcut.ImportData, StartShortcut.Messages -> Unit
    }

    private enum class ModeChange { Leave }

    /** In the other mode the empty tab that is left goes: it was only the way there. */
    private fun newTab(isPrivate: Boolean) {
        if (isPrivate && unlocksFirst { newTab(true) }) return
        val left = windows.store.selectedTabID(id)?.let { windows.store.tabs[it] }?.takeIf { it.isPrivate != isPrivate && windows.store.isUntouchedEmpty(it.id) && (it.isPrivate || windows.store.isFallback(it.id)) }
        val takesFallback = windows.store.loneFallback(id, isPrivate) == windows.store.selectedTabID(id) && windows.store.selectedTabID(id) != null
        val pours = this.isPrivate != isPrivate
        if (pours && !isPrivate) Signposter.event(Signposts.privateMode, ModeChange.Leave)
        GalleryTabs(id, isPrivate, closing) { windows.store }.run { if (pours && !isPrivate) emptyOrNew() else new() }
        left?.let { val _ = closing.close(it.id) }
        follow(windows.store.window(id))
        val _ = screen.focusField(if (takesFallback) StartMaking.Door.TakesFallback else StartMaking.Door.NewTab, pours)
    }

    /** Once the site is opened anyway, here or in another tab, trying again helps. */
    private fun isStopped(tab: EngineTab, failure: PageFailure) =
        failure.reason == LoadFailure.BlockedByPlain && PageOrigin.of(failure.address).host.let { it != null && !services.blocking.openedPages.contains(it, tab.isPrivate) }

    /** No Try Again: the same rule would stop the page again. */
    private fun stoppedState(tab: EngineTab, why: Stopped): PageStateView.State {
        val openAnyway = PageStateView.State.Button(getString(Words.string.s_open_anyway_69edfe13)) {
            Signposter.event(Signposts.pageStateAction, StateAction.OpenAnyway)
            Signposter.interval(Signposts.openPageAnyway) { services.blocking.openedPages.set(PageOrigin.of(why.failure.address).host, isIn = true, tab.isPrivate) }
            // Not a reload: that would ask to send the form of a page that came from one.
            tab.load(why.failure.address)
        }
        val goBack = PageStateView.State.Button(getString(Words.string.s_go_back_b8d99df1)) {
            Signposter.event(Signposts.pageStateAction, StateAction.GoBack)
            goBack()
        }.takeIf { why.canGoBack }
        return PageStateView.State(getString(why.failure.reason.words), goBack ?: openAnyway, openAnyway.takeIf { goBack != null })
    }

    /** What Android would do if it were asked for the local network. Null: not looked yet. */
    private var localNetwork: AccessState? = null
    /** The page that was tried again by itself since Plain may use it. */
    private var allowedTry: Pair<TabID, String>? = null
    private val localNetworkQuestion = registerForActivityResult(RequestPermission()) { _ -> lookAtLocalNetwork { access, mayExplain -> access.answered(SystemFeature.LOCAL_NETWORK, mayExplain) } }

    private val mayExplainNotices get() = SystemFeature.NOTIFICATIONS.permissions.any(::shouldShowRequestPermissionRationale)

    /** Null: a test run asks nobody. */
    internal suspend fun noticesState(access: SystemAccess) = if (TestIsolation.isActive) null else access.state(SystemFeature.NOTIFICATIONS, mayExplainNotices)

    /** Files come without it too, so whatever is answered is only written down. */
    internal suspend fun askForNotices(access: SystemAccess) {
        // Not over the locked screen. Nothing is written down, so the next file asks.
        if (privateCover.isLocked) return
        val how = askAndroid(SystemFeature.NOTIFICATIONS.permissions)
        if (how != Asked.Nobody) { val _ = access.answered(SystemFeature.NOTIFICATIONS, mayExplainNotices, wasShown = how == Asked.Shown) }
    }

    private fun localNetworkState(failure: PageFailure): PageStateView.State {
        if (localNetwork == null) lookAtLocalNetwork(::localNetworkNow)
        return PageStateView.State(getString(failure.reason.words), if (mayUseLocalNetwork(this)) PageStateView.State.Button(getString(Words.string.s_reload_bdc090ec)) { watched?.let { tryAgain(it, failure) } } else when (localNetwork) {
            AccessState.DENIED_FOR_GOOD -> PageStateView.State.Button(getString(Words.string.s_open_settings_3f940108), ::openOwnSettings)
            AccessState.BLOCKED_BY_POLICY -> null
            else -> PageStateView.State.Button(getString(Words.string.s_allow_e213c161)) { localNetworkQuestion.launch(SystemFeature.LOCAL_NETWORK.permissions.single()) }
        })
    }

    private suspend fun localNetworkNow(access: SystemAccess, mayExplain: Boolean) = access.state(SystemFeature.LOCAL_NETWORK, mayExplain)

    /** One after the other: the answer to Android's question is written down before the next look. */
    private var looks: Job? = null
    private fun lookAtLocalNetwork(state: suspend (SystemAccess, Boolean) -> AccessState) {
        val before = looks
        looks = lifecycleScope.launch {
            before?.join()
            localNetwork = state(services.access, SystemFeature.LOCAL_NETWORK.permissions.any(::shouldShowRequestPermissionRationale))
            localNetworkMayHaveChanged()
        }
    }

    private val saysLocalNetwork get() = (said?.second as? Failed)?.failure?.reason == LoadFailure.LocalNetwork
    private fun localNetworkMayHaveChanged() {
        if (!saysLocalNetwork) return
        said = null
        showBars()
    }

    private object Retried
    private object NoPrivate
    /** Its process ended again and again. */
    private object Crashed
    /** Nothing brings its page back. */
    private object Expired

    /** @property closed the sentence that names the network which the phone keeps from Plain, in place of the failure's own */
    private data class Failed(val failure: PageFailure, @param:StringRes val closed: Int?)

    // --- An address whose site cannot be found ---

    /** What stands in place of the error. Paper alone while Plain looks for what was meant. */
    private fun corrected(tab: EngineTab, failure: PageFailure): Any? = services.browser().corrections.of(tab.id, failure)?.let { if (it is AddressCorrections.Shown.Offer) it else Retried }

    private enum class Meant { Pick, Search, Retry }

    private fun offer(of: AddressCorrections.Shown.Offer): DidYouMeanView.Content {
        val load = of.load
        fun does(what: Meant, then: () -> Unit) {
            if (watched?.id != load.tab) return
            Signposter.event(Signposts.didYouMeanAction, what)
            entered.replaced()
            then()
        }
        return DidYouMeanView.Content(
            of.tried, of.hosts, load.text, { host -> of.address(host)?.let { does(Meant.Pick) { loadTyped(load.tab, it, null) } } }, { does(Meant.Search) { entered.search(load.text) } },
        ) {
            retry.begin(load.tab, load.address, failures)
            does(Meant.Retry) { loadTyped(load.tab, load.address, load.text) }
        }
    }

    internal fun showBarsOf(tab: TabID) { if (watched?.id == tab) showBars() }

    internal fun tellCorrection(tab: TabID, note: AddressCorrections.Note) {
        if (watched?.id != tab) return
        val toast = when (note) {
            is AddressCorrections.Note.WentTo -> Toast(getString(Words.string.s_went_to_instead_85a18ab7, note.host), shorter = getString(Words.string.s_went_to_67a0fccc, note.host))
            is AddressCorrections.Note.Searched -> Toast(getString(Words.string.s_cant_find_searched_instead_b1207cae, note.host), shorter = getString(Words.string.s_searched_instead_9c16f9ec))
        }
        // It may have waited under a sheet, and the tab changed meanwhile.
        screen.say(toast) { watched?.id == tab }
    }
    private enum class StateAction { GoBack, OpenAnyway, ReloadAfterCrash }

    /** Plain's own rules keep the page out. */
    private data class Stopped(val failure: PageFailure, val canGoBack: Boolean)

    private fun tryAgain(tab: EngineTab, failure: PageFailure) {
        retry.begin(tab.id, failure.address, failure.number)
        services.browser().corrections.typedFor(tab.id, failure)?.let { loadTyped(it.tab, it.address, it.text) } ?: tab.reload()
    }

    /** The internet is back. */
    internal fun loadAgain(typed: TypedLoad): Boolean {
        if (watched?.id != typed.tab || engines?.isSeen != true) return false
        Signposter.event(Signposts.reconnectRetry)
        loadTyped(typed.tab, typed.address, typed.text)
        return true
    }

    /** From the first load on that failed for want of a network. */
    private var isAskingForNetwork = false

    /** Only where Android itself says so. In doubt the phone is offline. */
    @StringRes private fun closedNetwork(failure: PageFailure): Int? {
        if (failure.reason != LoadFailure.Offline) return null
        val closed = services.network.closed
        if (!isAskingForNetwork) {
            // First: it answers at once, and that comes here again.
            isAskingForNetwork = true
            whileStarted(closed, ::networkChanged)
        }
        return when (closed.value) {
            ClosedNetwork.MOBILE -> Words.string.s_cellular_data_is_off_for_plain_e998f50b
            ClosedNetwork.WIFI -> Words.string.s_wi_fi_is_off_for_plain_eb84e631
            ClosedNetwork.OTHER, null -> null
        }
    }

    private fun networkChanged(closed: ClosedNetwork?) {
        val (id, why) = said ?: return
        // It is open again, perhaps since the person was in the settings: what they wanted comes by itself.
        if (closed == null && why is Failed && why.closed != null) watched?.takeIf { it.id == id && it.state.value.run { failure == why.failure && !isLoading } }?.let { tryAgain(it, why.failure) } else showBars()
    }

    private fun openOwnSettings() {
        Signposter.event(Signposts.openSettings)
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    }

    internal val browserQuestion = BrowserQuestion(TimeSource.Monotonic, ::openDefaultApps)
    private val browserAnswer = registerForActivityResult(StartActivityForResult()) {
        reminder.answered(isYes = it.resultCode == RESULT_OK)
        lookAtBrowserRole()
    }

    /** Asks the person, by Android's own question, to make Plain the default browser. Where Android shows none, its list of default apps opens. */
    internal fun askForBrowserRole() = reminder.question.ask(hasWindowFocus()) {
        Signposter.event(Signposts.defaultBrowserPrompt)
        browserAnswer.launch(browserRoleQuestion(this))
    }

    private fun openDefaultApps() = try {
        startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        true
    } catch (_: RuntimeException) { false }

    private fun lookAtBrowserRole() {
        services.browserReminder.begin()
        // One that is read before the person is back is no answer.
        val isAnswer = reminder.awaitsRole
        lifecycleScope.launch {
            val role = services.defaultBrowser.refresh()
            if (isAnswer) reminder.settle(role)
        }
    }

    private val reminderPlaces = object : ReminderPlaces {
        override val isRegular get() = !isPrivate
        override val isFreshSearch get() = values.isFreshSearch
        override val isEmpty get() = arePlacesReady && windows.store.selectedTabID(id)?.let(places::isEmpty) != false
        override val isInSight get() = isUp && hasWindowFocus() && screen.showsReminder
        override fun changed() = screen.untypedChanged()
        override fun ask() = askForBrowserRole()
        override fun openList() = openDefaultApps()
        override fun isDone() {
            Haptics.play(HapticKind.Success)
            screen.announce(getString(Words.string.s_plain_is_your_default_0edbd3b8))
        }
    }
    private val reminder: ReminderRow by lazy(LazyThreadSafetyMode.NONE) { services.reminder(id).also { it.attach(reminderPlaces) } }

    private fun troubleState(trouble: EngineTrouble) = when (trouble) {
        is EngineTrouble.TooOld -> PageStateView.State(
            getString(Words.string.s_engine_tooold_2dc4399e), update?.let { PageStateView.State.Button(getString(Words.string.s_engine_update_863a4703)) { openStore(it) } },
        )
        EngineTrouble.DoesNotStart ->
            PageStateView.State(getString(Words.string.s_engine_doesnotstart_f2f5138a), PageStateView.State.Button(getString(Words.string.s_try_again_df0fe9e0), services.freshStart::begin))
    }

    private fun storePage(trouble: EngineTrouble.TooOld): Intent? {
        val page = Intent(Intent.ACTION_VIEW, "market://details?id=${trouble.provider ?: return null}".toUri())
        return page.takeIf { packageManager.resolveActivity(it, ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())) != null }
    }

    private fun openStore(page: Intent): Unit = try { startActivity(page) } catch (_: ActivityNotFoundException) {
        // The store went since it was asked for.
        update = null
        said = null
        showBars()
    }

    /** The person came here from another window, and the engine has not heard it. */
    private var isWanted = false

    private fun tellWanted() {
        if (!isWanted || watched == null) return
        isWanted = false
        engines?.isWanted()
    }

    /** Once it knows its tab: whoever waits for the window asks for that. */
    private fun tellSeen() { if (engines?.isSeen == true && watched != null) services.windowsSeen.came(id) }

    private fun showPages() {
        if (engines != null && !followsChoices) {
            followsChoices = true
            whileStarted(services.siteChanges) { if (siteFacts(factsOf) != facts) showBars() }
        }
        // Before the first frame there is no engine, and nobody may ask for one: the bar shows what the store knows. Nor does a page of the other mode come into this screen.
        // A page that is locked is not on the screen: what it asks meanwhile is asked of nobody.
        val isLocked = isPrivate && services.privateLock.isLocked
        val shown = if (engines == null || isLocked || windows.store.window(id)?.showsPrivate != isPrivate) emptyList() else services.browser().pages.shownIn(windows.store.window(id))
        val tab = shown.firstOrNull()
        // A lock that opens with no page left tells the bar too, which waited for one.
        val isAnother = tab !== watched || isLocked != wasLocked
        wasLocked = isLocked
        // A choice that the window before this one had no time for.
        if (isAnother) tab?.reloadOwed()
        if (isAnother) screen.endFind()
        // First: what waited for this window goes on at once, and may have something to say in it.
        watched = tab
        engines?.show(shown)
        tellWanted()
        tellSeen()
        if (isAnother) {
            unwatch()
            screen.follow(tab, isLocked)
            // Nobody sees a window that is stopped, and its screen may be of another mode than what the store shows by then.
            if (tab != null) watch = listOf(whileStarted(tab.state) { showBars() }, whileStarted(tab.hasDied) { showBars() }, whileStarted(tab.heldPopups) { showBars() }, whileStarted(tab.trackers.map { it?.all?.count }.distinctUntilChanged()) { showBars() }, whileStarted(tab.progress) { screen.progress(it) })
        }
        showBars()
    }

    // --- What its pages ask ---

    internal val prompts = PagePrompts({ screen }) { !isFinishing && !isDestroyed }
    private fun <I, O, A : Any> Awaited<A>.register(key: String, contract: ActivityResultContract<I, O>, answer: (O) -> A): ActivityResultLauncher<I> {
        lateinit var launcher: ActivityResultLauncher<I>
        launcher = activityResultRegistry.register(key, contract) {
            came(id, key, answer(it))
            // Later: the registry is still at work with this key.
            window.decorView.post { launcher.unregister() }
        }
        return launcher
    }

    private fun phoneQuestion(key: String) = services.phoneQuestions.register(key, RequestMultiplePermissions()) { it.isNotEmpty() }
    private fun otherApp(key: String) = services.pickedFiles.register(key, StartActivityForResult()) { it }

    internal enum class Asked { Nobody, Shown, Unseen }

    private var questionWatch: QuestionWatch? = null

    /** Android's own question. Returns when it is over. Unseen: Android answered by itself. */
    internal suspend fun askAndroid(permissions: List<String>): Asked {
        val watch = QuestionWatch(TimeSource.Monotonic, hasWindowFocus())
        val answer = services.phoneQuestions.underSheet {
            phoneQuestion(it).launch(permissions.toTypedArray())
            questionWatch = watch
        }
        if (questionWatch === watch) questionWatch = null
        return if ((answer as? Awaited.Answer.Came)?.it != true) Asked.Nobody else if (watch.wasShown()) Asked.Shown else Asked.Unseen
    }

    /** What another app answers to [intent]. */
    internal suspend fun answerOf(intent: Intent): Awaited.Answer<ActivityResult> = services.pickedFiles.underSheet { otherApp(it).launch(intent) }

    /** What [launch] opens lies over the page until its answer, or until nobody waits for one: then the page is rather covered than seen. A second one while the place is taken opens nothing. */
    private suspend fun <A : Any> Awaited<A>.underSheet(launch: (String) -> Unit): Awaited.Answer<A> {
        var isOpen = false
        return try {
            answer(id) {
                launch(it)
                isOpen = true
                privateCover.rule.ourSheetOpens()
            }
        } finally { if (isOpen) privateCover.rule.ourSheetIsOver() }
    }

    /** Why a page got nothing. False: it has no words, or its page is not on the screen. */
    internal fun tell(tab: EngineTab, notice: AccessNotice): Boolean {
        val words = notice.message?.read(::localizedString)?.takeIf { tab === watched } ?: return false
        Signposter.event(Signposts.systemAccessNotice)
        val settings = Toast.Button(getString(Words.string.s_settings_74a883a0)).takeIf { notice.opensSettings }
        val stay = Toast.Stay.Timed(if (notice.isInstruction) FixedChoices.toastInstructionDuration else FixedChoices.toastDuration)
        screen.say(Toast(words, button = settings, stay = stay, action = ::openOwnSettings), isFailure = true)
        return true
    }

    /** No app of the phone takes the link that was tapped. */
    internal fun tellNothingOpened(tab: EngineTab) { if (tab === watched) screen.say(Toast(getString(Words.string.s_couldnt_open_this_link_4f9efbe3)), isFailure = true) }

    private var heldNotices = 0

    /** "Pop-up blocked", with Open. @return takes it away. Null: it has no place here now */
    internal fun tellHeldBack(tab: EngineTab, notice: PopupNotice): (() -> Unit)? {
        if (tab !== watched || !screen.isPageBare) return null
        Signposter.event(Signposts.popupNotice)
        // Each its own: the next one is there before this one is told to leave.
        val name = "popups.${heldNotices++}"
        val allow = Toast.Choice(getString(Words.string.s_allow_pop_ups_cf8bad8b), Glyph.Popups, notice.site, identifier = "toast.allowPopups") {
            if (!notice.allow()) return@Choice
            Haptics.play(HapticKind.Selection)
            showBars()
        }
        screen.say(
            Toast(
                PagePopups.notice(notice.count).read(::localizedString), id = name, button = Toast.Button(getString(Words.string.s_open_ed077f3d)),
                menu = if (notice.offersAllow) listOf(allow) else emptyList(),
            ) { val _ = notice.open() },
        )
        return { screen.unsay(name) }
    }

    /** Whether the site of the page may open pop-ups. Null where that is no question. */
    private fun popups(tab: EngineTab?): Boolean? {
        val site = FaviconRules.siteKey(tab?.state?.value?.address) ?: return null
        val isAllowed = site in services.popupSites.of(tab!!.isPrivate)
        return isAllowed.takeIf { PagePopups.showsSiteSetting(isAllowed, tab.heldPopups.value) }
    }

    private fun allowPopups(isAllowed: Boolean, of: PageOrigin) {
        val tab = watched ?: return
        val site = FaviconRules.siteKey(of.address) ?: return
        Signposter.event(Signposts.popupsAllowedChange)
        services.popupSites.of(tab.isPrivate).set(site, isAllowed)
        showBars()
    }

    /** What the site on screen asked for, as the sheet will show it. */
    internal var sitePermissions = emptyMap<SitePermission, SitePermissionValue>()
        private set
    private var siteOf: Pair<TabID, String>? = null
    private var siteRead: Job? = null

    /** @param isAnew it may have changed, though the site is the same */
    internal fun readSite(isAnew: Boolean = false) {
        val tab = watched
        val site = tab?.state?.value?.address?.let { PermissionSite.of(it, it) }
        val now = site?.let { tab.id to it }
        if (now == siteOf && !isAnew) return
        if (now != siteOf) sitePermissions = emptyMap()
        siteOf = now
        siteRead?.cancel()
        if (now == null) return
        siteRead = lifecycleScope.launch {
            val permissions = services.permissions
            permissions.lookAgain(tab)
            // Its rows are not there while the database does not open.
            sitePermissions = try { permissions.values(tab, site) } catch (error: CancellationException) { throw error } catch (_: Exception) { return@launch }
            showBars()
        }
    }

    private fun choose(choice: SiteChoice.Permission, of: PageOrigin): (() -> Unit)? {
        val tab = watched ?: return null
        val site = PermissionSite.of(of.address, of.address) ?: return null
        Signposter.event(Signposts.sitePermissionChange)
        val isSaved = CompletableDeferred<Boolean>()
        services.permissions.choose(choice.isAllowed, choice.of, site, tab) { val _ = isSaved.complete(it) }
        return { val _ = lifecycleScope.launch { Haptics.play(choice.felt(isSaved.await())) } }
    }

    /** The site may have another answer. */
    internal fun siteChanged(site: String, isPrivate: Boolean) { if (siteOf?.second == site && watched?.isPrivate == isPrivate) readSite(isAnew = true) }

    // --- Its bars ---

    private var watched: EngineTab? = null
    private var wasLocked = false
    private var watch = emptyList<Job>()
    private fun unwatch() {
        watch.forEach(Job::cancel)
        watch = emptyList()
    }
    private var state = ChromeState()
    private var hasDownloads = false
    private var runningDownloads = 0
    /** The page that the bar speaks of until the stored tabs are read. */
    private var stored: LaunchHint? = null
    private var isLaunchSettled = false
    /** What the screen says of the choices for a site, and of which page. */
    private var facts = SiteFacts()
    private var factsOf: String? = null
    private var followsChoices = false

    /** The rules get one state for each change, and Back and the bar the same. */
    private fun showBars() {
        val shown = windows.store.selectedTabID(id)?.let { windows.store.tabs[it] }?.takeIf { it.isPrivate == isPrivate }
        val page = watched?.takeIf { it.id == shown?.id }?.state?.value
        state = windows.store.chromeState(id, isPrivate, page?.let { PageFacts(it.address, it.isLoading, it.canGoBack, it.canGoForward, isFailed = it.failure != null || it.isExpired, hasStopped = watched?.hasDied?.value == true) })
        val stored = stored.takeIf { shown == null && !isPrivate }
        stored?.let { state = it.chromeState }
        state = state.copy(hasDownloads = hasDownloads)
        screen.runningDownloads = runningDownloads
        ahead?.loads(state.condition == PageCondition.Loading)
        val notSecure = page?.security == PageSecurity.NotSecure || stored?.notSecure == true
        readSite()
        factsOf = page?.address ?: shown?.url
        facts = siteFacts(factsOf)
        look?.run { state = state.withLook(page, factsOf) }
        screen.show(
            state, PillPage.of(page?.address ?: shown?.url ?: stored?.url, services.searchEngine, notSecure),
            HistoryReach(back = page?.canGoBack == true, forward = page?.canGoForward == true), facts,
        )
        showState(watched?.takeIf { it.id == shown?.id })
        look?.changed(watched?.takeIf { it.id == shown?.id }, profile)
        // Where Plain says something in the page's place, its own ground is there.
        screen.ground(page?.ground?.takeIf { said == null }, isOfPageBefore = page?.address != null && shown?.id == arrival?.tab && said == null)
        val now = Arrival(shown?.id, page?.arrival)
        if (now != arrival) navigation += 1
        arrival = now
        this.page = BackState(tab = shown?.id, navigation = navigation, canGoBack = page?.canGoBack == true, returnsToOpener = shown?.let(windows.store::openerOf), layout = layout)
        backTurns()
    }

    // --- Back ---

    /** The page as Back sees it, and with what the screen has over it. Made at each change, not at each step of a finger. */
    private var page = BackState()
    private var backState = BackState()
    /** Which entry of which tab is there. The tab's number begins anew with another view, so any other one is another entry. */
    private data class Arrival(val tab: TabID?, val count: Long?)
    private var arrival: Arrival? = null
    /** Goes up with every entry that came, also one that a page made inside itself, and with every other tab. */
    private var navigation = 0L
    /** Goes up with every fold and resize. */
    private var layout = 0L

    private fun backTurns() {
        backState = screen.backState(page).copy(gallery = gallery.opening, splash = splash?.takeIf { it.isOn }?.id)
        if (hold.ends(backState)) screen.backCancelled()
        // Under the locked screen nothing goes back: Back leaves Plain.
        back.isEnabled = BackRules.next(backState) != null && !privateCover.isLocked
    }

    private fun goBack() {
        val tab = watched
        if (tab?.state?.value?.canGoBack == true) return tab.goBack()
        val entry = windows.store.selectedTabID(id)?.let { windows.store.tabs[it] } ?: return
        // The store shows the opener again.
        if (windows.store.openerOf(entry) != null) { val _ = closing.close(entry.id) }
    }

    private val closing by lazy(LazyThreadSafetyMode.NONE) { TabClosing(id, { windows.store }) { engines != null && services.browser().pages.wentOn(it) } }

    /** Brings back exactly [batch]. Null: nothing comes back from this close, and an offer from before must not read as its own. */
    private fun offerReopen(batch: UUID?, message: Int = Words.string.s_tab_closed_1d881d84, button: String = getString(Words.string.s_reopen_a886d1dc)) {
        if (batch == null) return screen.unsay(REOPEN)
        screen.say(Toast(getString(message), button = Toast.Button(button), id = REOPEN) {
            reopen(batch)
        })
    }

    /** The window may have gone private since it was offered: there no closed tab comes back. */
    private fun reopen(batch: UUID) = reopened { if (isPrivate) emptyList() else windows.store.reopenClosed(batch, fallbackWindow = id, profile = windows.store.profileID(id)) }

    private fun reopened(reopen: () -> List<TabID>) {
        Signposter.event(Signposts.tabReopen)
        val ids = reopen()
        Haptics.play(if (ids.isEmpty()) HapticKind.NothingThere else HapticKind.Tap)
        if (ids.isNotEmpty()) cameBack(ids)
    }

    private fun cameBack(ids: List<TabID>) {
        follow(windows.store.window(id))
        windows.reopened(ids, here = id)
    }

    private fun step(by: Int) {
        val list = windows.store.tabs(id, isPrivate)
        val at = list.indexOfFirst { it.id == windows.store.selectedTabID(id) }
        if (at >= 0) list.getOrNull(at + by)?.let { windows.store.select(it.id) }
    }

    internal val clips = Clips(this)

    private val asked = object : BrowserActions {
        override fun goTo(text: String) = go(text)
        override fun copy(address: String) {
            Signposter.event(Signposts.copyLink)
            copyLink(address, isPrivate)
            Haptics.play(HapticKind.Success)
        }
        override val profile get() = this@BrowserActivity.profile
        override fun held(address: String) = HeldPage(address, titleOf(address), profile)
        override fun share(page: HeldPage) = sharePage(page)
        override fun marks(page: HeldPage, then: (PageMarks?) -> Unit) = services.marks(page, then)
        override fun setFavorite(page: HeldPage, isOne: Boolean) = services.setFavorite(titled(page), isOne)
        override fun setSaved(page: HeldPage, isOne: Boolean) = services.setSaved(titled(page), isOne)
        override fun back() = goBack()
        override fun forward() { watched?.goForward() }
        override fun reload() { watched?.reload() }
        override fun reloadFromOrigin() {
            // The page may have begun to load while the menu was open.
            if (!ControlRules(state).reloadFromOrigin) return Haptics.play(HapticKind.NothingThere)
            // On the screen it looks like any reload: this says that the stronger one was taken.
            Haptics.play(HapticKind.Tap)
            watched?.reloadFromOrigin()
        }
        override fun history(forward: Boolean): List<PageStep> {
            val tab = watched ?: return emptyList()
            return tab.historySteps(forward).map { step -> PageStep(step.title, step.address, step.offset) { if (tab === watched) tab.go(step) } }
        }
        override fun find(found: (Found?) -> Unit, ended: () -> Unit) = watched?.find(found, ended)
        override fun stop() { watched?.stop() }
        override fun previousTab() = step(-1)
        override fun nextTab() = step(1)
        override fun newTab() {
            this@BrowserActivity.newTab(isPrivate)
        }
        override fun showAllTabs() = gallery.open()
        override fun reopenClosedTab() { reopened { windows.store.reopenLastClosed(windows.store.profileID(this@BrowserActivity.id), this@BrowserActivity.id) } }
        override val canReopen get() = windows.store.canReopen(this@BrowserActivity.id)
        override fun closes(): TabCloses? {
            val tab = windows.store.selectedTabID(id) ?: return null
            val others = windows.store.otherTabs(closedByCloseOthersOn = tab)
            val isPrivate = isPrivate
            val everyOne = windows.store.tabsToClose(byCloseAllIn = id, isPrivate = isPrivate)
            fun shown(batch: UUID?) = batch.also { follow(windows.store.window(id)) }
            return TabCloses(
                others.size, everyOne.size,
                tab = { offerReopen(shown(closing.close(tab))) },
                theOthers = {
                    Haptics.play(HapticKind.Close)
                    val batch = shown(closing.closeOthers(tab, others))
                    val count = windows.store.recentlyClosed.lastOrNull { it.id == batch }?.tabs?.size ?: 0
                    offerReopen(batch, if (count == 1) Words.string.s_tab_closed_1d881d84 else Words.string.s_tabs_closed_c37acf49, CloseOthersWording.reopen(count).read(::localizedString))
                },
                all = {
                    Haptics.play(HapticKind.Close)
                    offerReopen(shown(closing.closeAll(isPrivate, everyOne)), Words.string.s_tabs_closed_c37acf49)
                },
            )
        }
        /** The others come with the steps that bring their rows (`SiteSettingsItem.waitsFor`). */
        override fun site(choice: SiteChoice, of: PageOrigin): (() -> Unit)? {
            if (choice is SiteChoice.Permission) return choose(choice, of)
            if (choice is SiteChoice.Popups) return null.also { allowPopups(choice.isAllowed, of) }
            if (choice is SiteChoice.PhoneSettings) return ::openOwnSettings
            if (choice is SiteChoice.Appearance) return null.also { look?.choose(choice.pick, of.host, isPrivate) }
            if (choice is SiteChoice.AppearanceForAllSites) return null.also { useForAllSites(of) }
            if (choice is SiteChoice.PrivacyReport) return {
                chosenReport = choice.page
                val _ = screen.present(PRIVACY_REPORT_SHEET)
                chosenReport = null
            }
            val sites = services.blocking
            when (choice) {
                is SiteChoice.Desktop -> {
                    Signposter.event(Signposts.desktopSite)
                    services.siteModes.choose(choice.isOn, of.host, isPrivate)
                }
                is SiteChoice.Blocking -> Signposter.interval(Signposts.contentBlockingSiteToggle) { sites.blockingOff.set(of.host, isIn = !choice.isOn, isPrivate) }
                SiteChoice.ForgetOpenedPages -> Signposter.interval(Signposts.openPageAnyway) { sites.openedPages.set(of.host, isIn = false, isPrivate) }
                else -> error("Site Settings has no such row yet")
            }
            // By the tab, which outlives this window.
            val tab = watched ?: return null
            tab.owesReload(of)
            return tab::reloadOwed
        }
    }

    private fun useForAllSites(of: PageOrigin) {
        val name = when (look?.useForAllSites(of.host) ?: return) {
            PageAppearance.Dark -> Words.string.s_dark_60acc53f
            PageAppearance.Light -> Words.string.s_light_dbcd5e7b
            PageAppearance.Off -> Words.string.s_off_ca7981b4
        }
        screen.say(Toast(getString(Words.string.s_is_now_the_default_for_websites_007a4813, getString(name))))
    }

    /** A copy goes to other people. */
    private fun copyLink(address: String, isPrivate: Boolean) = clips.copyAddress(LinkTracking.cleaned(address, LinkTracking.Use.Sharing), isPrivate)

    /** The first frame comes before the choices, as before the engine. */
    private fun siteFacts(address: String?): SiteFacts {
        if (engines == null || address == null) return SiteFacts()
        val on = services.blocking.on(PageOrigin.of(address), isPrivate)
        val tab = watched?.takeIf { it.id == windows.store.selectedTabID(id) }
        return SiteFacts(isDesktop = tab?.state?.value?.isDesktop == true, isBlocking = on.blocksContent, wasOpenedAnyway = on.opensAnyway, report = tab?.let(::reportOf), appearance = services.looks.of(PageOrigin.of(address).host, isPrivate), permissions = sitePermissions, popups = popups(tab))
    }

    /** Null: the page on screen is another one, still loads, or failed. */
    private fun titleOf(address: String): String? =
        watched?.takeIf { state.condition == PageCondition.Loaded && it.state.value.address == address }?.let { windows.store.tabs[it.id] }?.title?.ifBlank { null }

    /** A page that was still loading may have got its title since. */
    private fun titled(page: HeldPage) = page.copy(title = page.title ?: titleOf(page.address))

    /** The page's title heads the system's sheet: the newest one, as long as the page is still on screen. A page that failed has only the address that was tried. */
    private fun sharePage(page: HeldPage) {
        Signposter.event(Signposts.share)
        share(page.address, titleOf(page.address) ?: page.title)
    }

    private fun share(address: String, title: String? = null) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, LinkTracking.cleaned(address, LinkTracking.Use.Sharing))
        title?.let { send.putExtra(Intent.EXTRA_TITLE, it).putExtra(Intent.EXTRA_SUBJECT, it) }
        privateCover.rule.ourSheetOpens()
        startActivity(Intent.createChooser(send, null))
    }

    /** False: there was nothing to go to. */
    private fun go(text: String): Boolean {
        val isSomething = entered.go(text)
        if (!isSomething) Haptics.play(HapticKind.NothingThere)
        return isSomething
    }

    private val entered by lazy(LazyThreadSafetyMode.NONE) {
        Entered(
            lifecycleScope, services.chosenEngine::onceRead, ::drawn, ::here,
            gone = { tab -> val _ = windows.flows.window(id).first { windows.store.tabs[tab] == null } },
            // Before the first frame nothing has failed yet.
            forget = { if (firstFrame.isDrawn) services.browser().corrections.forget(it) }, ::load,
        )
    }

    /** The search closes before the first frame is there, so this is asked as something is entered. */
    private fun here() = EnteredPlace(id, windows.store.selectedTabID(id), isPrivate, values.isFreshSearch)

    private fun load(entered: EnteredLoad) {
        // Without this the store would open the tab in another window.
        if (windows.store.window(id) == null) return
        val tab = windows.store.tabForEntered(entered.place, isPrivate, places::isEmpty) ?: return
        if (entered.learned != null) windows.store.tabs[tab]?.let { services.visits.picked(it, entered.learned, entered.address) }
        loadTyped(tab, entered.address, entered.typed)
    }

    private fun loadTyped(tab: TabID, address: String, typed: String?) {
        val browser = services.browser()
        browser.pages.load(tab, address, VisitKind.Typed)
        val there = browser.pages.tab(tab)
        if (typed == null || there == null) browser.corrections.forget(tab)
        else browser.corrections.typed(TypedLoad(tab, typed, address, there.isPrivate, there.state))
    }

    // --- Dictation ---

    private var isTopmost = false

    private fun coverChanged() {
        showSystemBars()
        tellCover()
    }

    private fun tellCover() { if (::screen.isInitialized) screen.veil(BrowserScreen.Veil.PrivateCover, privateCover.isUp) }

    private fun dictation(of: BrowserScreen) = FieldDictation(
        services.speech,
        DictationAsk(
            lifecycleScope, { services.access.state(SystemFeature.MICROPHONE, mayExplainMicrophone) }, { askAndroid(SystemFeature.MICROPHONE.permissions) },
            { services.access.answered(SystemFeature.MICROPHONE, mayExplainMicrophone, wasShown = it) },
        ),
        of.dictationWindow(::tellDictation), { resources.configuration.locales[0] },
    ) { wait, act ->
        val item = Runnable(act)
        of.postDelayed(item, wait.inWholeMilliseconds);
        { of.removeCallbacks(item) }
    }

    private val mayExplainMicrophone get() = SystemFeature.MICROPHONE.permissions.any(::shouldShowRequestPermissionRationale)

    private fun tellDictation(notice: DictationNotice) {
        Signposter.event(Signposts.systemAccessNotice)
        val words = when (notice) {
            DictationNotice.Off -> getString(Words.string.s_microphone_is_off_for_plain_2613baba)
            DictationNotice.Restricted -> getString(Words.string.s_microphone_is_restricted_63854409)
            DictationNotice.Unavailable -> getString(Words.string.s_dictation_isnt_available_right_now_6afad296)
            DictationNotice.LanguageComes -> getString(Words.string.s_dictation_languagecomes_d9228032, resources.configuration.locales[0].getDisplayLanguage(Locale.forLanguageTag(FixedChoices.appLanguage)))
        }
        val isOff = notice == DictationNotice.Off
        val settings = Toast.Button(getString(Words.string.s_settings_74a883a0)).takeIf { isOff }
        // A download is under way: the tap did something.
        val haptic = if (notice == DictationNotice.LanguageComes) HapticKind.Tap else HapticKind.NothingThere
        screen.say(Toast(words, button = settings, haptic = haptic, action = if (isOff) ::openOwnSettings else null), isFailure = true)
    }

    // --- What the field finds ---

    private val search by lazy(LazyThreadSafetyMode.NONE) {
        val read: suspend (ProfileID, String) -> AddressBarCandidates? = { profile, typed -> services.core().databases.database(profile)?.addressBarCandidates(typed) }
        val readAhead: suspend (ProfileID) -> Unit = { services.core().databases.database(it)?.readAddressSearchAhead() }
        WindowSearch(id, { isPrivate }, { windows.store }, lifecycleScope, read, readAhead, places, reminder = reminder, kept = services.emptyField) { screen.found(it) }
    }

    private val places = object : SearchPlaces {
        override fun load(address: String, learned: String?) = entered.pick(address, learned)
        override fun search(words: String) = entered.search(words)
        override fun isEmpty(tab: TabID) = windows.store.tabs[tab]?.url == null &&
            watched?.takeIf { it.id == tab }?.state?.value?.run { address != null || isLoading || failure != null } != true
        override fun comeForward(window: WindowID) = windows.bringForward(window)
        override fun nothingThere() = Haptics.play(HapticKind.NothingThere)
        override fun windowIsGone() {
            nothingThere()
            screen.say(Toast(getString(Words.string.s_that_window_was_closed_92893cbb)))
        }
        override fun address(tab: TabID) = watched?.takeIf { it.id == tab }?.state?.value?.address ?: windows.store.tabs[tab]?.url
        override fun reopen(batch: UUID) = this@BrowserActivity.reopen(batch)
        override fun untypedChanged() = screen.untypedChanged()
        override fun editFavorites() { val _ = screen.present(FAVORITES_SHEET) }
        override val areTabsRead get() = arePlacesReady
    }

    // --- The gallery ---

    internal val gallery: WindowGallery by lazy(LazyThreadSafetyMode.NONE) {
        WindowGallery(this, id, object : GalleryHost {
            override val store get() = windows.store
            override val isOnFold get() = this@BrowserActivity.isOnFold
            override val showsPrivate get() = isPrivate
            override fun followStore() = follow(windows.store.window(id))
            override fun reopened(ids: List<TabID>) = cameBack(ids)
            override fun copyLink(address: String, isPrivate: Boolean) = this@BrowserActivity.copyLink(address, isPrivate)
            override fun share(address: String) = this@BrowserActivity.share(address)
            override fun search() { val _ = screen.focusField() }
            override val closing get() = this@BrowserActivity.closing
            override fun offerReopen(batch: UUID) = this@BrowserActivity.offerReopen(batch)
            override val pictures get() = services.browser().pictures
            override fun takePictures() { engines?.takePictures() }
            override fun galleryChanged() {
                screen.isUnderGallery = gallery.isOpen
                showSystemBars()
                hideFromOthers()
                backTurns()
            }
        })
    }

    // --- The app's places ---

    private var arePlacesReady = false
    /** The window's, once it is known; never the ordinary one in its place. */
    private val profile get() = windows.store.window(id)?.profileID
    private val features = FeatureSheets { name ->
        when (name) {
            HISTORY_SHEET -> FeatureSheet(Words.string.s_history_0e769600, Signposts.historyShow) { context, place ->
                historySheet(context, place.name, place.menu, services.history(profile), PagesOf(place), profile)
            }
            READING_LIST_SHEET -> FeatureSheet(Words.string.s_reading_list_227df04f, Signposts.readingListShow) { context, place ->
                readingListSheet(context, place.name, place.menu, services.readingList(profile), PagesOf(place), profile)
            }
            FAVORITES_SHEET -> FeatureSheet(Words.string.s_favorites_7a1f2a83, Signposts.favoritesEditorOpen) { context, place ->
                favoritesSheet(context, place.name, place.menu, services.favorites(profile), PagesOf(place), profile)
            }
            // Of the page that is there. One that has none does not come back with the window.
            PRIVACY_REPORT_SHEET -> (chosenReport ?: watched?.let(::reportOf))?.let { page ->
                FeatureSheet(Words.string.s_privacy_report_ba5dbbaf, Signposts.privacyReportOpen) { context, place ->
                    privacyReportSheet(context, place.name, place.menu, PageTrackersReport(page) { services.privacyReport(profile) }) { place.close() }
                }
            }
            SETTINGS_SHEET -> FeatureSheet(Words.string.s_settings_74a883a0, Signposts.settingsShow) { context, place ->
                settingsSheet(context, place.name, place.menu, services.settingsModel(), services.privacyReport(profile), aboutPlain(), services.offersBrowser, object : SettingsActions {
                    override fun askForBrowserRole() { val _ = this@BrowserActivity.askForBrowserRole() }
                    override fun open(url: String) = place.close { val _ = windows.store.open(url = url, window = id, isPrivate = isPrivate) }
                    override fun done() = place.close()
                }, services.clearing)
            }
            DOWNLOADS_SHEET -> FeatureSheet(Words.string.s_downloads_d5fdc1af, Signposts.downloadsShow) { context, place ->
                val downloads = services.browser().downloads
                downloadsSheet(context, place.name, place.menu, ListOfDownloads(downloads) { showsPrivateFile = it }, filesOf(downloads) { place.close() })
            }
            else -> null
        }
    }

    internal fun filesOf(downloads: Downloads, closes: () -> Unit) = FilesOfDownloads(this, downloads, closes, privateCover.rule::ourSheetOpens) { privateCover.isLocked }

    /** Whose toast goes with its row. */
    private val saidOf = HashSet<UUID>()

    /** A download that this window began has ended. */
    internal fun says(download: Download) {
        val words = when (download.state) {
            Download.State.Finished -> Words.string.s_downloaded_a60b0371
            Download.State.Failed, Download.State.OnlyInPage -> Words.string.s_didnt_download_b9bfc1b1
            Download.State.Running, Download.State.Cancelled -> return
        }
        val isFailure = download.state != Download.State.Finished
        val toast = Toast(
            getString(words, download.name), name = download.name, button = Toast.Button(getString(Words.string.s_show_0df6f1ca)), haptic = if (isFailure) HapticKind.Failed else HapticKind.Success, id = "${download.id}",
        ) { val _ = screen.present(DOWNLOADS_SHEET) }
        saidOf += download.id
        // Show leads to its row. A private file is named on a private screen alone, and neither after its session nor while its tabs are locked.
        screen.say(toast, isFailure) { services.browser().downloads.list.value.mayName(download, isPrivate) }
    }

    /** From its row, only while its sheet is made: nothing else keeps what a page had stopped. */
    private var chosenReport: PageReport? = null

    private fun reportOf(tab: EngineTab): PageReport? {
        val counted = tab.trackers.value ?: return null
        return counted.on(tab.state.value)?.takeIf { it.count > 0 }?.let { PageReport(PrivacyReportSite.name(counted.page.host.orEmpty()), it, tab.isPrivate) }
    }

    private inner class PagesOf(private val sheet: SheetPlace) : PageListActions {
        override fun open(url: String) = sheet.close { entered.pick(url, learned = null) }
        override fun copy(url: String) = asked.copy(url)
        override fun done() = sheet.close()
    }

    private fun noteLook() = TestIsolation.note(if (resources.configuration.isNightModeActive) "lookNight" else "lookDay")

    private val shape = Configuration()
    private val bars = WindowBars(this)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bars.fit()
        val what = shape.updateFrom(newConfig)
        if (what and ActivityInfo.CONFIG_UI_MODE != 0) noteLook()
        if (what and ActivityInfo.CONFIG_SCREEN_SIZE != 0) turns() else newLayout()
        // Size and look the views follow by themselves. Words and sizes of text they were made with.
        if (what and MADE_WITH != 0) {
            change(isPrivate)
            gallery.remake()
            privateCover.remake()
        }
        // The folds come in dp. The library tells them again to whoever asks anew.
        if (what and ActivityInfo.CONFIG_DENSITY != 0 && folding != null) followFolds()
    }

    private fun newLayout() {
        layout += 1
        page = page.copy(layout = layout)
        backTurns()
    }

    private val intervals = OpenIntervals { delay, act -> window.decorView.postDelayed(act, delay.inWholeMilliseconds) }
    private var turning = Interval.None

    /** The window has another size or bends: until the frame that shows it so. The new size and the new fold come one by one, and make one layout. */
    private fun turns() {
        newLayout()
        if (turning != Interval.None) return
        turning = intervals.begin(Signposts.foldTransition)
        if (turning == Interval.None) return
        val decor = window.decorView
        decor.viewTreeObserver.registerFrameCommitCallback {
            decor.post {
                intervals.arrived(Signposts.foldTransition, turning)
                turning = Interval.None
            }
        }
        decor.invalidate()
    }

    /** Also where it lies flat. */
    internal val isOnFold get() = windows.memory.folds(id).isNotEmpty()

    /** Who listens for the folds; null before anybody has asked. */
    internal var folding: Job? = null
        private set

    /** A window made anew has the last ones it knew until the library answers. */
    private fun followFolds() {
        folding?.cancel()
        folding = whileStarted(WindowReader.folds(this)) { folds ->
            if (folds == windows.memory.folds(id)) return@whileStarted
            windows.memory.keep(id, folds)
            turns()
            screen.folds(folds)
            gallery.foldsChanged()
        }
    }

    private fun watchFirstFrame() {
        shape.setTo(resources.configuration)
        val decor = window.decorView
        decor.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var isSeen = false
            override fun onDraw() {
                if (isSeen) return
                isSeen = true
                // The turn that shows the window is over when the next frame begins. What waits for the first frame comes after it, so nothing of that is in it.
                Choreographer.getInstance().postFrameCallback {
                    launch?.firstFrame()
                    splash?.play(it)
                    decor.post {
                        decor.viewTreeObserver.removeOnDrawListener(this)
                        if (!isDestroyed) begun()
                    }
                }
            }
        })
    }

    /** Taken off in [onDestroy]: Android can keep the root of a window that has ended, and with it whatever listens there. */
    private val frames = ViewTreeObserver.OnDrawListener { engines?.draws() }

    /** The window is on the screen: now what costs time. */
    private fun begun() {
        Haptics.prepare()
        services.startCore()
        joinEngine()
        window.decorView.viewTreeObserver.addOnDrawListener(frames)
        lifecycleScope.launch {
            // The words go again when an engine that was given up answers after all.
            services.browser().pool.trouble.dropWhile { it == null }.collectLatest { found ->
                // No page comes while it is there, and the picture would stand for one that nobody can use.
                if (found != null) dropPicture()
                // A button that could do nothing is never shown, so this is asked before anything is.
                if (found is EngineTrouble.TooOld) update = withContext(Dispatchers.Default) { storePage(found) }
                trouble = found
                showBars()
            }
        }
        lifecycleScope.launch {
            services.browser().pool.hasNoPrivateProfile.collect {
                if (hasNoPrivate == it) return@collect
                hasNoPrivate = it
                showBars()
            }
        }
        lifecycleScope.launch {
            services.browser().downloads.list.collect { list ->
                if (saidOf.isNotEmpty()) {
                    val gone = saidOf - list.mapTo(HashSet()) { it.id }
                    saidOf -= gone
                    for (id in gone) screen.unsay("$id")
                }
                runningDownloads = list.count { it.state == Download.State.Running }
                screen.runningDownloads = runningDownloads
                if (hasDownloads == list.isNotEmpty()) return@collect
                hasDownloads = list.isNotEmpty()
                showBars()
            }
        }
        TestLaunch.whenStoreIsReady(lifecycleScope) {
            services.core()
            windows.load()
        }
        lifecycleScope.launch {
            windows.load()
            settle()
        }
        firstFrame.drawn()
        // Android obliges no maker to say that a phone has a hinge.
        if (folding == null) followFolds()
        services.prepareLinks()
        lifecycleScope.launch { drawAhead() }
        services.followFavorites()
        services.followAppearance()
    }

    // --- The search's drawings, ahead of its first opening ---

    /** Null once they are made, as nearly always. */
    private var ahead: SearchAhead? = null

    private suspend fun drawAhead() {
        val note = DrawnAheadNote(applicationContext)
        if (services.drewAhead || withContext(Dispatchers.Default) { note.isThere() }) return
        val drawings = SearchDrawings(withPrivateLook(isPrivate))
        ahead = SearchAhead(
            MainLine(), drawings.count,
            // Someone types.
            isBusy = { services.drewAhead || window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true },
            draw = { piece, done -> drawings.draw(piece, mainExecutor, done) },
        ) {
            ahead = null
            services.drewAhead(note)
        }.also {
            it.loads(state.condition == PageCondition.Loading)
            it.seen(isSeen)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        ahead?.disturbed()
    }

    // --- What it leaves ---

    override fun onSaveInstanceState(outState: Bundle) {
        screen.keep()
        super.onSaveInstanceState(outState)
        WindowState.write(windows.saved(id, isPrivate), outState)
    }

    override fun onSaveInstanceState(outState: Bundle, outPersistentState: PersistableBundle) {
        super.onSaveInstanceState(outState, outPersistentState)
        WindowState.writeIdentity(windows.saved(id, isPrivate), outPersistentState)
    }

    override fun finish() {
        isEndedByApp = true
        super.finish()
    }

    override fun onDestroy() {
        splash?.leave()
        screen.keep()
        search.end()
        reminder.detach(reminderPlaces)
        if (isFinishing) services.endReminder(id)
        gallery.end()
        privateCover.end()
        look?.close()
        engines?.leave(isForGood = isFinishing)
        window.decorView.viewTreeObserver.removeOnDrawListener(frames)
        windows.destroyed(this, id, isFinishing, isEndedByApp, isChangingConfigurations)
        // One that was made anew and never came to the screen has not said so.
        if (!isChangingConfigurations && windows.live(id) == null) services.privateLock.window(id, showsPrivate = false)
        screen.dictation?.close()
        // Who still waits for a sheet to go would hold this window.
        screen.replaced()
        if (isFinishing) {
            services.launches.ended(id)
            services.windowsUp.end(id)
            services.windowsSeen.end(id)
            services.phoneQuestions.end(id)
            services.pickedFiles.end(id)
            services.windowClosed(taskId)
        }
        super.onDestroy()
    }

    private companion object {
        const val COVER = 1
        /** The offer after a close: the next one takes its place. */
        const val REOPEN = "reopen"
        const val MADE_WITH = ActivityInfo.CONFIG_LOCALE or ActivityInfo.CONFIG_LAYOUT_DIRECTION or ActivityInfo.CONFIG_FONT_SCALE or
            ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT or ActivityInfo.CONFIG_DENSITY
    }
}
