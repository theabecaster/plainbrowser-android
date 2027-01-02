package com.plainbrowser.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.activity.result.ActivityResult
import com.plainbrowser.core.browsercore.BackgroundWork
import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.EarlyResult
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.Idna
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PrivateLock
import com.plainbrowser.core.browsercore.PrivateLockRules
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SharedPage
import com.plainbrowser.core.browsercore.SiteModes
import com.plainbrowser.core.browsercore.SiteOverlay
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.tabStateFileLimit
import com.plainbrowser.core.signposts.LaunchIntervals
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.AppTabs
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.MemoryRelease
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.SavedPage
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.SettingsStore
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.core.storage.ShareAnswer
import com.plainbrowser.core.storage.ShareListAnswer
import com.plainbrowser.core.storage.SharePlace
import com.plainbrowser.core.storage.ShareSaves
import com.plainbrowser.core.storage.SiteChoiceStore
import com.plainbrowser.core.storage.SiteChoices
import com.plainbrowser.core.storage.StoredBrowserAsks
import com.plainbrowser.core.storage.addFavorite
import com.plainbrowser.core.storage.hasPrivatePages
import com.plainbrowser.core.storage.knownHosts
import com.plainbrowser.core.storage.marks
import com.plainbrowser.core.storage.removeFavorite
import com.plainbrowser.core.storage.removeFromReadingList
import com.plainbrowser.core.storage.saveForLater
import com.plainbrowser.core.storage.setIn
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.referencedTabIDs
import com.plainbrowser.engine.browserimport.ImportReader
import com.plainbrowser.engine.contentblocking.BlockingChoices
import com.plainbrowser.engine.contentblocking.PageBlocker
import com.plainbrowser.engine.systemsync.SystemSync
import com.plainbrowser.engine.web.BitmapForm
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.HostLookup
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.SiteList
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.SitePermissions
import com.plainbrowser.engine.web.StoredAnswers
import com.plainbrowser.engine.web.TabPictures
import com.plainbrowser.engine.web.WebDownloads
import com.plainbrowser.engine.web.WindowCamera
import com.plainbrowser.engine.webwebview.WebViewFactory
import com.plainbrowser.engine.webwebview.rules
import com.plainbrowser.platform.android.CameraFiles
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.platform.android.DefaultBrowser
import com.plainbrowser.platform.android.KeystoreKeys
import com.plainbrowser.platform.android.PhoneStart
import com.plainbrowser.platform.android.Pictures
import com.plainbrowser.platform.android.DownloadJobs
import com.plainbrowser.platform.android.SavedDownloads
import com.plainbrowser.platform.android.SystemOwnerCheck
import com.plainbrowser.platform.android.engineNoteFolder
import com.plainbrowser.platform.android.importFolder
import com.plainbrowser.platform.android.keyNames
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.platform.android.mayUseLocalNetwork
import com.plainbrowser.platform.android.openTasks
import com.plainbrowser.platform.android.phoneNetwork
import com.plainbrowser.platform.android.phoneNotesFolder
import com.plainbrowser.platform.android.releaseMemoryWhenAsked
import com.plainbrowser.platform.android.reminderFile
import com.plainbrowser.platform.android.storeFolder
import com.plainbrowser.platform.android.AndroidSpeech
import com.plainbrowser.platform.android.systemAccess
import com.plainbrowser.platform.android.tabPictureFolder
import com.plainbrowser.platform.android.tabStateFolder
import com.plainbrowser.platform.android.widgetFavorites
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.feature.sheets.ClearModel
import com.plainbrowser.ui.feature.sheets.FavoritesModel
import com.plainbrowser.ui.feature.sheets.HistoryFailure
import com.plainbrowser.ui.feature.sheets.HistoryModel
import com.plainbrowser.ui.feature.sheets.PrivacyReportModel
import com.plainbrowser.ui.feature.sheets.ReadingListModel
import com.plainbrowser.ui.feature.sheets.SettingsModel
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** What every way into Plain needs: the window, a push, a worker, a widget. */
class CoreServices internal constructor(val databases: Databases, val main: AppDatabase, val edition: EditionCore)

/** What only a window needs: the engine and what stands around it. Each part comes with its step. */
class BrowserServices internal constructor(val pool: EnginePool, val pages: TabPages, val downloads: Downloads, val pictures: TabPictures<Bitmap>, internal val camera: WindowCamera, internal val corrections: AddressCorrections)

/** No answer, and a phone that forbids to ask, are both a no. It holds its thread. */
private fun hasAddress(host: String) = try { InetAddress.getAllByName(host).isNotEmpty() } catch (_: UnknownHostException) { false } catch (_: SecurityException) { false }

private object Worker : BackgroundWork {
    override suspend fun <T> run(work: () -> T): T = withContext(Dispatchers.Default) { work() }
}

/** A stored list for the engine's tabs. */
private fun SiteChoiceStore<Map<String, Unit>, Unit>.asList() = object : SiteList {
    override fun contains(site: String) = site in this@asList
    override fun set(site: String, isIn: Boolean) = this@asList.setIn(site, isIn)
}

/** The same for the content blocker, whose private choices are its own. */
private fun SiteChoiceStore<Map<String, Unit>, Unit>.asOverlay() = SiteOverlay({ choices.value.keys }, ::setIn)

/** The one place where Plain's services are made and handed to each other (docs/plan/01, 2.3). Making it opens nothing. */
class AppServices(private val context: Context, private val launch: LaunchIntervals, gate: RestoreGate = RestoreGate.NothingToRestore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // They outlive a start that failed, so that the next one does not open the same files a second time.
    private val databases = Databases(gate) {
        // Whoever opens the first store of a test run empties its folder before.
        TestIsolation.prepare()
        storeFolder(context)
    }
    private val edition = SharedStart(scope) { editionCore(context, scope) }

    private val shared = SharedStart(scope) {
        // The gate comes first, inside the opening: a restore that is unfinished must be settled before any file is read.
        val main = databases.main()
        val core = CoreServices(databases, main, edition.get())
        releaseMemoryWhenAsked(context, MemoryRelease(databases))
        databases.maintainDaily()
        // What a dead process left behind. Nobody waits for it; what fails is found by the next start.
        scope.launchBeside { recover(core.edition) }
        scope.launchBeside { ImportReader.clear(importFolder(context)) }
        scope.launchBeside { CameraFiles(context).clear() }
        scope.launchBeside { Pictures(context).clearPrivate() }
        scope.launchBeside { settings.load() }
        core
    }

    /** The core, built once however many ask, off the main thread. After a failure the next caller tries again. */
    suspend fun core(): CoreServices = shared.get()

    /** For a start of the process in which perhaps nobody asks for the core: what is owed must still be found. Returns at once. */
    fun startCore() { scope.launchStart(shared) }

    /** What the person chose, for every window. Read as the core comes. */
    internal val settings by lazy { SettingsStore({ core().main }, scope) }

    private val settingsOfApp by lazy { SettingsOfApp(settings) }
    internal val chosenEngine by lazy { ChosenEngine(settingsOfApp) }
    /** For what the screen shows. What sends words to it asks [ChosenEngine.onceRead]. */
    internal val searchEngine get() = chosenEngine.now

    private var isDressed = false

    /** Plain's own light or dark is the system's to keep, so the next launch and its splash have it from their first frame. Once in a process. */
    internal fun followAppearance() {
        if (isDressed) return
        isDressed = true
        scope.launchBeside { settings.current.filterNotNull().map { it.settings.appearance }.distinctUntilChanged().collect { AppearanceOfApp.set(context, it) } }
    }

    /** For the card in another app's share sheet. */
    internal val shareSaves by lazy { ShareSaves(databases) }
    /** What its two buttons do. A test gives another one, whose disk is full or slow. */
    internal var saveShared: suspend (SharedPage, SharePlace) -> ShareAnswer = { page, place -> shareSaves.save(page, place) }
    internal var saveSharedList: suspend (String, List<String>) -> ShareListAnswer = { share, urls -> shareSaves.saveList(share, urls) }

    /** Nothing redraws before the widget is there (docs/plan/03, P3-37), and no site is asked before the loader is (docs/plan/02, 7.9). */
    private val systemSync by lazy { SystemSync(databases, scope, { widgetFavorites(context) }, redraw = {}) }
    private var isFollowing = false

    /** For a window that is drawn. Once in a process, and late enough to be in nobody's way. */
    fun followFavorites() {
        if (isFollowing) return
        isFollowing = true
        scope.launchBeside {
            delay(FixedChoices.systemSyncLaunchDelay)
            systemSync.follow()
        }
    }

    internal val launches = LaunchScreens(launch) { intervals, saved, isPrivate ->
        LaunchScreen(
            intervals, saved, isPrivate, memory = { LaunchMemory(launchFolder(context)) }, decode = { ImageDecoder.decodeBitmap(ImageDecoder.createSource(it)) },
            besideSearch = if (intervals === launch) readsReminder(defaultBrowser) else ({}),
        )
    }

    /** Beside the process's own start alone: every later window finds the dates read. */
    private fun readsReminder(browser: DefaultBrowser): () -> Unit = {
        val asks = storedAsks().read()
        val now = Clock.System.now()
        // On most days the dates alone say no, and Android is not asked.
        if (asks?.settled(now)?.mayShow(now) == true) browser.readEarly()
        earlyAsks.give(asks)
    }

    internal val splashes by lazy(LazyThreadSafetyMode.NONE) { Splashes(context) }

    private val recorder = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    internal val launchRecords by lazy(LazyThreadSafetyMode.NONE) { LaunchRecords({ LaunchMemory(launchFolder(context)) }) { work -> recorder.launch { work() } } }

    private val main by lazy(LazyThreadSafetyMode.NONE) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    private val appLinks by lazy(LazyThreadSafetyMode.NONE) { AppLinks(TimeSource.Monotonic, ::searchEngine) }

    /** The private tabs' file is not there yet: `AppTabs` reads none and says that it wrote one, until E6 brings it. */
    private val registry by lazy(LazyThreadSafetyMode.NONE) {
        val sinceStart = { SystemClock.elapsedRealtimeNanos().nanoseconds }
        val tabs = AppTabs(main, databases::main, PhoneStart()::line, { openTasks(context, besides = noWindows) }, sinceStart, UUID::randomUUID) { session, writer ->
            TabStore(session, writer, background = Worker, personalName = context.getString(Words.string.s_personal_845f9286))
        }
        // Nobody can sign in yet: what an account asked for opens the Messages list (05 brings the account).
        WindowRegistry(main, sinceStart, tabs, TaskOpener(context) { doorKeeper.front as? Door }, CommandAccount { null }, appLinks).also {
            it.follow(launchRecords::follow)
            it.isPrivateLocked = { privateLock.isLocked }
        }
    }

    /** Every window and its tabs, in memory from the first moment. On the main thread, before the first frame too: making it opens nothing. */
    val windows: WindowRegistry get() {
        check(context.mainLooper.isCurrentThread) { "windows belong to the main thread" }
        return registry
    }

    /** Reads what the doors bring, one after the other. */
    private val reader = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    /** After the first frame: unpacks the table for hosts with letters outside ASCII. A link that needs it sooner waits for it there. */
    fun prepareLinks() { reader.launch { Idna.toAscii("\u00e9") } }

    /** The search's drawings were made in this process ([SearchAhead]). */
    internal var drewAhead = false
        private set

    internal fun drewAhead(note: DrawnAheadNote) {
        drewAhead = true
        TestLaunch.drewAhead()
        main.launch {
            delay(FixedChoices.searchAheadNote)
            withContext(Dispatchers.Default) { note.write() }
        }
    }

    /** The clock is the one of the main thread's line. */
    internal val doorKeeper by lazy(LazyThreadSafetyMode.NONE) {
        val line = Handler(Looper.getMainLooper())
        DoorKeeper({ SystemClock.uptimeMillis().milliseconds }, { turn, time, act ->
            line.removeCallbacksAndMessages(turn)
            line.postAtTime(act, turn, time.inWholeMilliseconds)
        }, { read, answer -> reader.launch { read().let { line.post { answer(it) } } } }, windows::isInUse, windows.commands::add, TaskOpener(context)::openDoors)
    }

    private suspend fun mainIsIdle() = suspendCancellableCoroutine { wait -> Looper.myQueue().addIdleHandler { false.also { if (wait.isActive) wait.resume(Unit) } } }
    private fun endProcess() = Process.killProcess(Process.myPid())

    private val lazyFreshStart = lazy(LazyThreadSafetyMode.NONE) { windows.freshStart({
        mainIsIdle()
        // A history that cannot be written is no reason to keep the person from another try.
        val _ = owedVisits.write()
        owedStates.write()
    }, ::endProcess) }

    /** For the button that stands where the engine did not start. */
    internal val freshStart by lazyFreshStart
    /** Null, as nearly always: no such button was shown. */
    internal val freshStartIfAny get() = if (lazyFreshStart.isInitialized()) freshStart else null

    private val tasks = ClosedTasks { openTasks(context).map { it.id } }

    /** For the steps that bring work without a window, and for the menu of a picture. */
    internal val workUnseen = WorkUnseen()

    private val nobodyThere = object : Owed { override val isDone get() = windows.isDeserted && doorKeeper.isIdle }
    /** Asked only when a private session got no profile, so the engine is there. */
    private val pickers = object : Owed { override val isDone get() = !browserServices.pool.hasPicker }
    private val sharedPages = object : Owed { override val isDone get() = shareSaves.isIdle }
    private val owedVisits = object : Owed {
        override suspend fun write() = !lazyVisits.isInitialized() || lazyVisits.value.writeAll()
        override val isDone get() = !lazyVisits.isInitialized() || lazyVisits.value.isAllWritten
    }

    private val owedReminder = object : Owed {
        override suspend fun write() = !lazyReminder.isInitialized() || browserReminder.write()
        override val isDone get() = !lazyReminder.isInitialized() || browserReminder.isWritten
    }

    private val owedStates = object : Owed {
        override suspend fun write(): Boolean {
            if (lazyStates.isInitialized()) lazyStates.value.flush()
            return isDone
        }
        override val isDone get() = !lazyStates.isInitialized() || lazyStates.value.isAllWritten
    }

    /** Each goes out as it is chosen: here only the last one's end is waited for. */
    private val owedChoices = object : Owed {
        override suspend fun write(): Boolean {
            if (lazySiteChoices.isInitialized()) siteChoices.flush()
            return true
        }
        override val isDone get() = true
    }

    /** The engine cannot say later whether another one came. */
    private val cookies = object : Owed {
        override suspend fun write() = browserServices.pool.write()
        override val isDone get() = true
    }
    private val quietEnd by lazy(LazyThreadSafetyMode.NONE) { QuietEnd(main, ::mainIsIdle, listOf(nobodyThere, tasks, pickers, sharedPages, workUnseen, owedVisits, owedChoices, owedReminder, owedStates, windows.ofTabs, cookies), ::endProcess) }

    /** A window is made in [task]. */
    internal fun windowMade(task: Int) = tasks.isBack(task)

    /** The person closed the window of [task]. */
    internal fun windowClosed(task: Int) {
        tasks.closed(task)
        if (!lazyBrowser.isInitialized() || !browserServices.pool.needsNewStart) return
        quietEnd.windowClosed()
    }

    /** What the pages may use of the phone. Main thread. */
    internal val permissions get() = shell.permissions
    internal val popupSites get() = shell.popupSites

    /** The window where somebody asks for the unlock: the question stands over it, whichever Android calls the one in use by then. */
    internal var unlocksIn: WindowID? = null

    /** Of the private tabs in all windows. */
    internal val privateLock: PrivateLock by lazy(LazyThreadSafetyMode.NONE) {
        fun pages() = if (lazyBrowser.isInitialized()) browserServices.pages else null
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val owner = ownerOfBuild(object : OwnerCheck {
            override val canAsk get() = SystemOwnerCheck.canAsk(keyguard)
            override suspend fun ask(): OwnerCheck.Answer {
                val window = unlocksIn?.let(windows::live) as? Activity ?: return OwnerCheck.Answer.Cancelled
                return SystemOwnerCheck(window, PrivateLockRules.unlockReason.read(window::localizedString)).ask()
            }
        })
        val turn = Handler(Looper.getMainLooper())
        // What plays is told as it changes, so there is nothing to ask the engine again.
        PrivateLock(main, owner, { val _ = turn.post(it) }, { windows.store.hasPrivatePages || pages()?.showsPrivateAddress == true }, { pages()?.playsPrivateMedia == true }, {}).apply {
            onChange = {
                // First: no window draws a private row once it is locked.
                areDownloadsLocked = isLocked
                downloadsIfAny?.privateTabsAreLocked = areDownloadsLocked
                windows.allLive.forEach(OpenWindow::lockChanged)
                if (!isLocked) behindLock.opened()
            }
        }
    }
    internal val behindLock: BehindLock by lazy(LazyThreadSafetyMode.NONE) { BehindLock { privateLock.isLocked } }

    internal val windowsUp = WindowsUp()

    /** Those on the screen that know their tab, a phone's other app in front of them or not. */
    internal val windowsSeen = WindowsUp()

    /** What a window waits for from Android's questions, and from other apps. */
    internal val phoneQuestions = Awaited<Boolean>()
    internal val pickedFiles = Awaited<ActivityResult>(::letGo)
    private fun letGo(late: ActivityResult) { main.launch(Dispatchers.IO) { PagePicker.letGo(context, late.data) } }

    /** Made for the first page that asks: it listens to the network from then on. */
    internal val access by lazy(LazyThreadSafetyMode.NONE) { systemAccess(context, accessOfBuild(main)) }

    /** One for all windows: one of them listens at a time. */
    internal val speech by lazy(LazyThreadSafetyMode.NONE) {
        speechAsked?.invoke()
        speechOfBuild { AndroidSpeech(context, main) }
    }

    /** Each window reads it again when it is used. */
    internal val defaultBrowser by lazy(LazyThreadSafetyMode.NONE) { DefaultBrowser(context) }
    /** Plain can be made the browser, and is not. */
    internal val offersBrowser by lazy(LazyThreadSafetyMode.NONE) { defaultBrowser.role.map { it == BrowserRole.Open }.stateIn(main, SharingStarted.Eagerly, false) }

    private val lazyReminder = lazy(LazyThreadSafetyMode.NONE) {
        BrowserReminder(
            main, defaultBrowser.role, Clock.System::now, earlyAsks, { now -> withContext(Dispatchers.IO) { storedAsks().load(now) } },
            { asks -> withContext(Dispatchers.IO) { storedAsks().save(asks) } },
        )
    }
    internal val browserReminder by lazyReminder
    private val earlyAsks = EarlyResult<DefaultBrowserAsks>()
    private fun storedAsks() = StoredBrowserAsks(reminderFile(context))

    private val reminderRows = HashMap<WindowID, ReminderRow>()

    /** The reminder in this window's field, until [endReminder]. */
    internal fun reminder(window: WindowID) = reminderRows.getOrPut(window) { ReminderRow(browserReminder, main) }

    internal fun endReminder(window: WindowID) { reminderRows.remove(window)?.end() }

    private val shell by lazy(LazyThreadSafetyMode.NONE) {
        val links = OpenDoor(BuildConfig.LINK_SCHEME, BuildConfig.DEBUG)
        // Each time of the store that is there then: another one comes once it is read.
        val windowID = { tab: TabID -> windows.store.windowID(tab) }
        val window = { tab: TabID -> windowID(tab)?.let(windows::live) as? Activity }
        val permissions = SitePermissions(main, StoredAnswers { core().main }, WindowAccess(window, windowID, windowsUp) { access }) { tab, notice -> (window(tab.id) as? BrowserActivity)?.tell(tab, notice) == true }
        permissions.changed = { site, isPrivate -> windows.allLive.forEach { (it as? BrowserActivity)?.siteChanged(site, isPrivate) } }
        val isInFront = { tab: TabID -> windows.store.run { windowID(tab)?.let(::window) }?.panes?.contains(tab) == true }
        // What a page asked for just before its lock closed may still wait for the window to come back: it does not open over the locked screen.
        val mayOpen = { tab: TabID -> isInFront(tab) && !(windows.store.tabs[tab]?.isPrivate == true && privateLock.isLocked) }
        // Only in a window that shows the tab: nothing opens over another page.
        suspend fun opens(tab: TabID, intent: Intent, over: suspend () -> Unit): Awaited.Answer<ActivityResult>? {
            windowsUp.until(windowID(tab) ?: return null)
            val asking = (window(tab) as? BrowserActivity)?.takeIf { mayOpen(tab) && !it.isFinishing } ?: return null
            val answer = asking.answerOf(intent)
            // Who chose nothing has nothing that waits.
            if (answer !is Awaited.Answer.Came || answer.it.resultCode != Activity.RESULT_OK || windows.store.tabs[tab]?.isPrivate != true) return answer.also { if (it != Awaited.Answer.NoApp) over() }
            var hasPassed = false
            return try {
                hasPassed = behindLock.mayPass(asking.id, over)
                if (hasPassed) answer else Awaited.Answer.Nobody
            } finally { if (!hasPassed) letGo(answer.it) }
        }
        val picker = PagePicker(main, CameraFiles(context), ::opens, { permissions.mayTakePictures(it) { mayOpen(it.id) } }, MimeTypeMap.getSingleton()::getMimeTypeFromExtension)
        PagesOfTheShell(window, isInFront, { browserServices.pages }, links::command, { windows.commands.add(Delivery(it)) }, permissions, SiteLists(siteChoices.popups.asList()), appLinks, main, picker, ::forgetPrivateChoices, ::searchEngine) { downloadsIfAny }
    }

    /** What the person chose for single sites. Made with the shell and read with the engine: a start without a window has none. */
    private val lazySiteChoices = lazy(LazyThreadSafetyMode.NONE) { SiteChoices(databases::main, scope) }
    internal val siteChoices by lazySiteChoices

    /** Making it reads nothing. */
    private val blocker by lazy(LazyThreadSafetyMode.NONE) {
        PageBlocker(context.assets, siteChoices.run { BlockingChoices(blockingOff.asOverlay(), cookieBannersOff.asOverlay(), openedPages.asOverlay()) })
    }

    /** Which sites come as their desktop page. */
    internal val siteModes by lazy(LazyThreadSafetyMode.NONE) { siteChoices.contentModes.run { SiteModes({ choices.value }, ::set) } }

    /** What the person chose for the content blocker on single sites. */
    internal val blocking get() = blocker.choices

    private val suggestionNotes by lazy(LazyThreadSafetyMode.NONE) { SuggestionNotes({ core().main }, scope) }

    /** How the person wants sites to look. It reads nothing by being made. */
    private val lazyLooks = lazy(LazyThreadSafetyMode.NONE) {
        PageLooks(siteChoices.pageAppearances.choices, siteChoices.pageAppearances::set, settingsOfApp, suggestionNotes, main) { Haptics.play(HapticKind.NothingThere) }
    }
    internal val looks by lazyLooks

    private fun forgetPrivateChoices() {
        blocker.choices.forgetPrivate()
        siteModes.forgetPrivate()
        looks.forgetPrivate()
    }

    /** Says that a choice for a site may have changed: in another window, in a page's own screen, or by a read that came late. */
    internal val siteChanges: Flow<Any> get() =
        siteChoices.run { merge(blockingOff.choices, openedPages.choices, blocking.blockingOff.private, blocking.openedPages.private, looks.changes) }

    /** The windows that are started, and whether there was a time without one since the last. */
    private var startedWindows = 0
    private var wasAway = false

    internal fun windowStarted() {
        startedWindows += 1
        if (!wasAway) return
        wasAway = false
        if (lazyLooks.isInitialized()) looks.beginSession()
    }

    /** @param isReplaced the same window comes again at once, with another size or look */
    internal fun windowStopped(isReplaced: Boolean) {
        startedWindows -= 1
        if (startedWindows == 0 && !isReplaced) wasAway = true
    }

    private val lazyVisits = lazy(LazyThreadSafetyMode.NONE) { Visits(scope) { core().databases.database(it)?.history } }

    internal val visits by lazyVisits

    /** What each profile has for the empty field. */
    internal val emptyField by lazy(LazyThreadSafetyMode.NONE) {
        EmptyFieldPages(main, EmptyFieldOfProfile(visits::settle, ::store)).also {
            visits.noted = it::visited
            visits.renamed = it::named
        }
    }

    /** Null to [then]: not known, which is not "no favorite". */
    internal fun marks(page: HeldPage, then: (PageMarks?) -> Unit) {
        val _ = main.launch { then(kept(page.profile) { it.marks(page.address) }?.run { PageMarks(isFavorite, isSaved) }) }
    }

    /** Saves it at once. @return plays how it ended, once it has */
    internal fun setFavorite(page: HeldPage, isOne: Boolean): () -> Unit {
        Signposter.event(Signposts.favoriteToggle)
        return keep(page) { if (isOne) it.addFavorite(page.address, page.title?.trim()?.ifEmpty { null }) else it.removeFavorite(page.address) }
    }

    /** As [setFavorite], in the reading list. */
    internal fun setSaved(page: HeldPage, isOne: Boolean): () -> Unit {
        if (!isOne) Signposter.event(Signposts.readingListRemove)
        return keep(page) {
            if (isOne) Signposter.interval(Signposts.readingListSave) { it.saveForLater(SavedPage(page.address, page.title)) } else it.removeFromReadingList(page.address)
        }
    }

    private fun keep(page: HeldPage, change: suspend (AppDatabase) -> Unit): () -> Unit {
        val isDone = main.async { kept(page.profile) { change(it); true } == true }
        return { val _ = main.launch { Haptics.play(if (isDone.await()) HapticKind.Success else HapticKind.NothingThere) } }
    }

    /** Null: the profile was deleted or is not known, or its file did not answer. */
    private suspend fun <T : Any> kept(profile: ProfileID?, work: suspend (AppDatabase) -> T): T? =
        try { store(profile)?.let { work(it) } } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }

    /** Fails for a window whose profile is not known (null): nothing falls to another profile. */
    private suspend fun store(profile: ProfileID?) = core().databases.database(checkNotNull(profile) { "no window" })

    /** For one opening of the Favorites screen. A change goes on when the window has gone. */
    internal fun favorites(profile: ProfileID?) = FavoritesModel(FavoritesOfProfile { store(profile) }, main)

    /** For one opening of Settings. A choice is saved also when the window has gone. */
    internal fun settingsModel() = SettingsModel(settingsOfApp, main, picked = { Haptics.play(HapticKind.Selection) }, refused = { Haptics.play(HapticKind.NothingThere) })

    /** For one opening of the Reading List screen. A change goes on when the window has gone. */
    internal fun readingList(profile: ProfileID?) = ReadingListModel(ReadingListOfProfile { store(profile) }, main)

    /** For one opening of the History screen. A delete goes on when the window has gone. */
    internal fun history(profile: ProfileID?) = HistoryModel(
        HistoryOfProfile(visits::flush, forgetSuggestion = clear::forgetSuggestion) { store(profile) }, main, failure = historyFailures.getOrPut(profile, ::HistoryFailure),
    ) { Haptics.play(HapticKind.Success) }
    private val historyFailures = HashMap<ProfileID?, HistoryFailure>()

    /** For one opening of the report. @param profile as in [history] */
    internal fun privacyReport(profile: ProfileID?) = PrivacyReportModel(PrivacyReportOfProfile(visits::flush) { core().databases.database(checkNotNull(profile) { "no window" }) }, main)

    /** A window leaves the screen, and Plain may end at any moment. */
    internal fun writeOwed() {
        if (lazyVisits.isInitialized()) lazyVisits.value.run { main.launch { flush() } }
        if (lazySiteChoices.isInitialized()) scope.launchBeside { siteChoices.flush() }
        if (lazyLooks.isInitialized()) scope.launchBeside { suggestionNotes.flush() }
        if (lazyReminder.isInitialized()) main.launch { val _ = browserReminder.write() }
    }

    /** One for the process: it knows the number from before any clear. */
    private val generation = ClearGeneration { phoneNotesFolder(context) }

    /** There from the start: it asks for the disk and the Keystore when it needs them, and what it is given waits in it until they answer. */
    private val tabFiles by lazy {
        TabStateFiles(SealedFiles("tab-state", KeystoreKeys(context), KeyLosses { phoneNotesFolder(context) }, keyNames, FixedChoices.tabStateFileLimit) { tabStateFolder(context) }, generation)
    }

    private val clear by lazy(LazyThreadSafetyMode.NONE) {
        val memory = object : ClearedInMemory {
            override suspend fun launchRecords() = launchRecords.clear()
            override suspend fun copies() {
                // Of a private session. Whoever keeps another choice for a private page in memory adds it to these.
                forgetPrivateChoices()
                permissions.forgetPrivateAnswers()
                popupSites.forgetPrivate()
                windows.allLive.forEach { (it as? BrowserActivity)?.readSite(isAnew = true) }
                browserServices.downloads.forget()
            }
            override suspend fun websites(profiles: Set<ProfileID>, end: Instant?, raise: suspend () -> Boolean) = browserServices.pool.clearWebsites(profiles, end, raise)
        }
        ClearOfApp(databases, siteChoices, suggestionNotes, generation, tabFiles, memory, visits::forgetWaiting, { Pictures(context).clearCopied(it) }, workUnseen) { phoneNotesFolder(context) }
    }

    /** One for the app: it goes on when its window has gone. */
    internal val clearing by lazy(LazyThreadSafetyMode.NONE) { ClearModel(main, clear::clear) { Haptics.play(HapticKind.Success) } }

    private val lazyStates = lazy(LazyThreadSafetyMode.NONE) { TabStates(main, generation, tabFiles) }

    /** A window leaves the screen: its page is asked before it rests, and Plain may end at any moment. */
    internal fun writeStates() { if (lazyStates.isInitialized()) lazyStates.value.run { main.launch { flush() } } }

    internal fun prepareStates() { if (lazyStates.isInitialized()) lazyStates.value.run { main.launch { prepare() } } }

    /** The pictures of tabs that no row names. Late enough to be in nobody's way, and only with the stored tabs in: without them every one would seem left. */
    private suspend fun removeLeftPictures(pictures: TabPictures<*>, began: Instant) {
        delay(FixedChoices.systemSyncLaunchDelay)
        val open = withContext(Dispatchers.Main) { windows.store.tabs.keys.toSet().takeIf { windows.isLoaded } } ?: return
        val keep = open + core().main.tabs.referencedTabIDs()
        // One of a tab that came since is younger.
        withContext(Dispatchers.Main) { pictures.prune(keep, began) }
    }

    /** Asked only once a load has failed. */
    internal val network by lazy(LazyThreadSafetyMode.NONE) { networkOfBuild(phoneNetwork(context)) }

    /** The pool asks for it, and is made before it. */
    private var downloadsIfAny: Downloads? = null
    /** The lock's last word, for a list that is made after it. To ask the lock there may end it, and that asks for the browser while it is made. */
    private var areDownloadsLocked = false
    internal var downloadJobsIfAny: DownloadJobs? = null
        private set

    private val lazyBrowser: Lazy<BrowserServices> = lazy(LazyThreadSafetyMode.NONE) {
        // Beside the engine's start, so that the first page waits for as little as can be: the rules, and what the person chose for them. The other choices come after these.
        val blocker = blocker
        val modes = siteModes
        val choices = scope.async {
            // The look of all sites is a setting. Its read began with the core.
            launch { settingsOfApp.load() }
            siteChoices.loadFirst()
        }
        scope.launchBeside { withContext(Dispatchers.IO) { blocker.prepare { runBlocking { val _ = choices.await() } } } }
        scope.launchBeside {
            choices.join()
            siteChoices.loadOthers()
            suggestionNotes.load()
        }
        val engine = WebViewFactory(context, main, blocker::rules, isConnected = { network.isConnected }, mayUseLocalNetwork = { mayUseLocalNetwork(context) }, wantsDesktop = modes::wantsDesktop, appearances = looks::choices)
        val web = WebDownloads { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val later = MainLater()
        lateinit var pages: TabPages
        val pictures = TabPictures(BitmapForm, main, { tabPictureFolder(context) }, changed = { pages.pictureChanged(it) })
        val camera = WindowCamera(pictures, later)
        val pool = EnginePool(engineOfBuild(engine), later, shell, engine.gate(privateSessionsOfBuild()) { engineNoteFolder(context) }, camera = camera) {
            web.close(it)
            downloadsIfAny?.endPrivateSession()
            // Nothing is hidden any more: asked now, the lock ends, and the next private tab begins open.
            val _ = privateLock.isLocked
        }
        pool.privateTabsAreLocked = { privateLock.isLocked }
        looks.follow(pool::appearancesChanged)
        val downloads = downloads(
            SavedDownloads(context), main, { core().main }, web, workUnseen, isOpen = { it in windows.store.tabs },
            DownloadNews(pool, main, { windows.store.windowID(it) }, windowsUp, { access }) { windows.live(it) as? BrowserActivity },
        ).also {
            it.privateTabsAreLocked = areDownloadsLocked
            downloadsIfAny = it
        }
        pages = TabPages(pool, main, lazyVisits.value, appLinks, lazyStates.value)
        val began = Clock.System.now()
        scope.launchBeside { removeLeftPictures(pictures, began) }
        windows.follow(pages::follow)
        windows.follow { store -> if (windows.isLoaded) lazyStates.value.sweep(store) { core().main.tabs.referencedTabIDs() } }
        prepareStates()
        main.launch {
            delay(FixedChoices.systemSyncLaunchDelay)
            downloads.load()
        }
        val jobs = downloads.jobs(context).also { downloadJobsIfAny = it }
        main.launch { downloads.tellPhone(context, jobs) }
        // A clear that the end of the process cut short is finished before a page comes.
        val clear = clear
        val isFinished = scope.async { clear.finishAtStart() }
        downloads.untilItMayRead = { isFinished.join() }
        pool.prepare(beforePages = { goes -> main.launch { isFinished.join(); goes() } }) {
            // Nobody waits for the view of the next new tab.
            Looper.myQueue().addIdleHandler { false.also { pool.warmUp() } }
        }
        fun window(tab: TabID) = windows.store.windowID(tab)?.let(windows::live) as? BrowserActivity
        val corrections = AddressCorrections(
            main, Dispatchers.Default, HostLookup(has = lookupOfBuild(::hasAddress)), { network.isConnected }, { network.connected },
            // Without the history there are still the endings and the sites that everybody knows.
            known = { try { core().main.knownHosts() } catch (gone: CancellationException) { throw gone } catch (_: Exception) { emptySet() } },
            resultsOf = { chosenEngine.onceRead().resultsURL(it) },
            goes = { load, address, note ->
                pages.load(load.tab, address, VisitKind.Typed)
                window(load.tab)?.tellCorrection(load.tab, note)
            },
            seen = { tab -> windows.store.windowID(tab)?.let { windowsSeen.until(it) } },
            again = { window(it.tab)?.loadAgain(it) == true },
            mayAsk = { load -> !load.isPrivate || windows.store.windowID(load.tab)?.let { behindLock.mayPass(it) } == true },
            changed = { window(it)?.showBarsOf(it) },
        )
        pages.closed = corrections::forget
        BrowserServices(pool, pages, downloads, pictures, camera, corrections)
    }
    private val browserServices: BrowserServices by lazyBrowser

    /** A test's ear: who asks for the engine, and when. */
    internal var browserAsked: (() -> Unit)? = null
    /** And for the recogniser, the first time. */
    internal var speechAsked: (() -> Unit)? = null

    /** For a window alone, on the main thread after its first frame. A push, a worker or a widget never asks. */
    fun browser(): BrowserServices {
        check(context.mainLooper.isCurrentThread) { "the browser's services belong to the main thread" }
        browserAsked?.invoke()
        return browserServices
    }
}
