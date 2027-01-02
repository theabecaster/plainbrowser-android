package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// What Plain decides on Android only. Each stands in parity/fixed-choices-overrides.json too, under "Android only".

/**
 * A window this wide and [regularWindowHeight] high is regular, as iOS's size classes say it: the medium size of Android's own window size
 * classes both ways (docs/plan/03, 2.3 item 1).
 */
val FixedChoices.regularWindowWidth get() = 600.0
val FixedChoices.regularWindowHeight get() = 480.0

/**
 * A launch shows its first frame within this time from the start of the process, or it fails its budget. A first run's wait for the splash's
 * pictures ends one frame before it (docs/plan/03, 2.9.5).
 */
val FixedChoices.launchFirstFrameLimit get() = 300.milliseconds

/**
 * A haptic that reaches the motor later than this after its moment is dropped: it would no longer belong to what is seen. Two frames at 60 Hz, as the iPhone
 * has it for the taps of a figure (`HapticFigurePlayer.latest`).
 */
val FixedChoices.hapticLatest get() = 33.milliseconds

/** How long a task has to be missing before its window counts as closed: Android moves tasks about, and one look can fall into that. */
val FixedChoices.windowGoneLook get() = 1.seconds

/** How long a window that was asked for counts as open before its Activity is there. After that the launch has failed. */
val FixedChoices.windowLaunchWait get() = 10.seconds

/**
 * How long a task that was woken may take until its Activity is there. Android can refuse to wake it and says nothing, so the next link opens a new window. A
 * cold start is through in a third of this. A link that still has no window by then gets its tab without one.
 */
val FixedChoices.windowWakeWait get() = 3.seconds

/**
 * How many files of private tabs that do not open now are kept beside today's (docs/plan/04, D8). One is the case that was thought of, a key that does not
 * answer; a second one leaves room for it to happen again. More would keep private tabs for good that nobody can see and nobody asked to keep.
 */
val FixedChoices.privateFilesAside get() = 2

/** Commands from outside that a window runs in one turn of the main thread: a frame of 8 ms has room for them, and fifty links are there in seven turns. */
val FixedChoices.commandsPerTurn get() = 8

/** Commands that are remembered as taken, so that the copy in a window's intent does not run a second time. Only the first of a burst has a copy. */
val FixedChoices.knownDeliveries get() = 100

/** How long after a link has come in Plain looks whether another one stands behind the window, at a door that Android has not made. */
val FixedChoices.doorLook get() = 300.milliseconds

/** A link that comes this soon after the last one was handed over belongs to a burst: no hand taps so fast on two links. */
val FixedChoices.doorBurst get() = 500.milliseconds

/** In a burst the window comes once no link has come for this long. */
val FixedChoices.doorQuiet get() = 100.milliseconds

/**
 * A longer address from outside opens nothing. Android copies a door's address into its lists of tasks, and addresses of 200,000 characters and more ended the
 * part of the phone that shows them. This is a third of that, and far above sign-in links and links that carry their data.
 */
val FixedChoices.doorAddressLimit get() = 65_536

/**
 * A door is in front, and Android has not said yet that the person is at it: this long a link waits for that word. Android itself waits as long for the app that
 * was used before to let go. Beside another app, in the other half of the screen, the word may never come.
 */
val FixedChoices.doorTopWait get() = 500.milliseconds

/**
 * A private window that was covered at Android's word shows its page again when the focus has not gone by then: the person stays. A phone took 17 to
 * 40 ms from the word to the focus, an emulator up to 240 ms with the keyboard open; this is twice that.
 */
val FixedChoices.recentsWordDoubt get() = 500.milliseconds

/** On a slow phone the focus may go later than that. Until then it covers the window again; after it, what takes the focus has nothing to do with the word. */
val FixedChoices.recentsWordLate get() = 2.seconds

/** In a burst that never pauses the window comes after this long. A person who sees nothing for longer taps again. */
val FixedChoices.doorWait get() = 200.milliseconds

/** The most tabs whose post, and whose chat, are kept for the next start (docs/plan/04, D8): iOS's private limit in `PostFrames` and `postOpeners`. */
val FixedChoices.tabPostLimit get() = 200

/**
 * The longest address text a window hands to Android with its saved state. All that an app hands over at once shares 1 MB, and beyond that Android ends the
 * app; a pasted `data:` address can be that long. A longer text still lives through everything but the end of the process.
 */
val FixedChoices.savedTextLimit get() = 8_192

/**
 * How long one of Plain's scripts in a page waits for the app's answer. WebKit has no limit: there an answer cannot get lost. The scripts
 * take a missing answer as "no", so it is long enough for a slow phone and short enough that nothing waits for good (docs/plan/02, 2.3).
 */
val FixedChoices.bridgeReplyTimeout get() = 10.seconds

/** Documents (the page and its frames) the app keeps for one web view. A page with more gets no scripted help in the rest. */
val FixedChoices.documentsPerView get() = 1000

/**
 * Plain's own glass where it draws what lies behind (docs/plan/03, 2.5 item 1): a blur of this many dp, enough that a card's title behind a button is no
 * second text, and colours this many times as strong, since a blur greys them. iOS's glass is the system's.
 */
val FixedChoices.glassBlur get() = 20.0
val FixedChoices.glassSaturation get() = 1.4

/** How far a menu's glass blurs what lies behind, in dp: a line of print is gone, and the edge of a sheet is still seen, as in the iPhone's pictures. */
val FixedChoices.menuGlassBlur get() = 12.0

/**
 * The white at the very edge of glass over a page, by night and by day; it is gone a few dp further in. The page itself cannot be blurred there, and this says that it
 * is glass. So much is in pictures of the iPhone's bar (docs/decisions.md, "The phone's bar").
 */
val FixedChoices.glassRimInk get() = 0.4
val FixedChoices.glassRimInkByDay get() = 0.9
/**
 * How much of the night's it is over a dark page, plain paper or the start screen, in a bluer ink that is gone sooner (`GlassLight.nightOverDark`). The three were
 * fitted together to pictures of the iPhone's bar, whose edge is 43, 53 and 60 steps of red, green and blue over paper, and 47, 49 and 52 over a dark page.
 */
val FixedChoices.glassLightOverDark get() = 0.85
/** Light glass over a dark page has no white at its edge but this much gold: its own paper, darker. */
val FixedChoices.glassGoldInk get() = 0.33
/** The ground of a page counts as dark when it is darker than this grey, of 1 for white. */
val FixedChoices.darkGroundWhite get() = 0.5

// Replies and answers from a notification (docs/decisions.md, "The app's shell" and "A reply also goes out directly").

/** A reply to a chat this phone does not know yet has its one try within this time. Sent minutes after it was written, it may answer something else by then. */
val FixedChoices.replySettleWindow get() = 60.seconds

/** One read of the queue for a reply or an answer. As long as iOS gives a reply from a notification (`replyWait`). */
val FixedChoices.replyReadLimit get() = 15.seconds

/**
 * One try to send a message that a notification left behind. Longer than the sender's own limits together, 4 rounds with a request for keys and one for the message,
 * 20 s each, so only a sender that hangs meets it: nothing else is sent, settled or read meanwhile. And well below the 10 minutes that Android gives a work.
 */
val FixedChoices.owedSendLimit get() = 180.seconds

/** What has ended the process this often in a row is no longer tried at once, only by the work that waits longer each time: it may be what ends it. */
val FixedChoices.owedQuickTries get() = 2

/**
 * The longest countdown, 4 hours, with its three extensions of 5 minutes. An answer that has waited this long for its countdown's message answers one that is
 * over, whatever the message says.
 */
val FixedChoices.countdownAnswerLife get() = 4.hours + 15.minutes

/** How long the words of a reply that was not sent wait for their chat. */
val FixedChoices.replyDraftLife get() = 30.days

/**
 * When the work beside the urgent one may start Plain again after its process died with a reply in it. Sooner would be a second try beside one that is still
 * under way: a request may take 20 s. It is no bound: Android's alarm for it may ring late by 75% of this, so 52.5 s after the reply is the usual time (52.7
 * and 52.8 s were measured), and later when it waits for the alarm of another app's job.
 */
val FixedChoices.owedTimedWorkDelay get() = 30.seconds

/**
 * The deletes of history that a session remembers, so that a visit, a pick or a tracker from before one that is told only after it is not written. That
 * takes seconds. It is far more than a person deletes meanwhile, and few enough to look through at every visit. iOS keeps 8 clears.
 */
val FixedChoices.historyRemovalsKept get() = 100

// The pages of the tabs (docs/plan/02, 2.12 and 2.14).

/** Tabs that keep their page, the ones on screen among them. Busy ones are kept beyond this. iOS's number (`EngineChoices.maxWebViews`); step 7.10 sets it for each phone. */
val FixedChoices.maxPages get() = 8

/** So often in [crashWindow] a tab on screen loads again by itself after its page's process ended. Once more, and it says that the page stopped. iOS's two numbers (`EngineChoices`). */
val FixedChoices.crashReloadLimit get() = 2
val FixedChoices.crashWindow get() = 30.seconds

/**
 * Of those, the tabs that also stay in their window, drawn, so that they are back without an empty picture: the tab shown last and the neighbours in the strip. Each
 * costs some 11 MB with a light page. Step 7.10 measures it again with real pages.
 */
val FixedChoices.maxKeptPages get() = 3

/** How long a page may take to say that it is drawn before it is asked again, and then before it is put into its window anew. The slowest of 120 took 77 ms. */
val FixedChoices.pageDrawnWait get() = 500.milliseconds

/** After a tab took the page that was made ahead, the next is made this much later: past the rise of the keyboard. iOS's three numbers (`EngineChoices`). */
val FixedChoices.rewarmDelay get() = 1.seconds

/** Something moves just then: once more after this, and at most [rewarmRetries] times. */
val FixedChoices.rewarmRetry get() = 150.milliseconds
val FixedChoices.rewarmRetries get() = 20

/** How long a page that has gone quiet still counts as playing: a stream that fills up again, the moment between two songs. */
val FixedChoices.mediaStateGrace get() = 10.seconds

/** How long a page may take to go to another entry of its list by itself (`WebViewPage.go`). A page that is stuck for longer goes nowhere. */
val FixedChoices.historyStepWait get() = 1.seconds

/** How long a page may lie under a plain cover while the page rules are asked about it (`PageDecisions`). After that it shows, and a late "no" still counts. */
val FixedChoices.pagesBackstopWait get() = 100.milliseconds

/**
 * How long a load of the next page waits for the engine's word that the page is there (`PageLineage.stops`), which ends the wait at once. On an emulator with WebView 149 the word came 3 ms
 * after such a load in the median and up to 19 ms on a quiet machine; on a busy one 50 ms was too short once in 180 loads. A page that never comes costs its loads the whole time.
 */
val FixedChoices.earlyLoadWait get() = 100.milliseconds

/** How long the words of a page wait after it lost the keys: it may be going (`bridge.js`). The end of a page came within 1 ms of that on an emulator with WebView 149. */
val FixedChoices.pageBlurWait get() = 100.milliseconds

/** A page may change its background at every frame. Its colour is read and told at most once in this time (`ground.js`), and the last one always. */
val FixedChoices.pageGroundWait get() = 250.milliseconds

/** How many classes and ids a page asks about at once (`hide.js`). The rest follows with the next picture after the answer. */
val FixedChoices.hideNamesPerQuestion get() = 500

/**
 * How many a document asks about in all, so that one which makes new names without an end keeps no thread of the app busy for ever. What is hidden by then stays hidden. Far above
 * any page: the specification of HTML, all of it on one page, has 74,000, and news sites and shops have up to 21,000 with all that their style sheets name.
 */
val FixedChoices.hideNamesPerPage get() = 400_000

/** A longer class or id is in no rule, and nobody asks about it. The longest one in the lists has 89 characters. */
val FixedChoices.hideNameLength get() = 1024

/** How often a page gets the sheet of hide rules back after it threw it out with its own (`hide.js`). One that goes on would do so at every change. */
val FixedChoices.hideSheetReturns get() = 10

/** What a page may keep in `sessionStorage`, in characters, to get it back with its tab (`place.js`). With more it gets nothing back: a part could mislead it. */
val FixedChoices.pageStorageLimit get() = 1_000_000

/** So long after its load a page that is still too short may grow, and is scrolled to where it was (`kept.js`). A finger ends it at once. */
val FixedChoices.keptPlaceWait get() = 10.seconds

/** How wide a desktop page is laid out, in CSS pixels, on a screen that is not wider itself (`wide.js`): what the engine gives a page that says nothing of its width. */
val FixedChoices.desktopPageWidth get() = 980

/** So long after its load a desktop page is made whole again if it is not (`wide.js`). Its first frames are over long before, and a person has hardly begun with Find. */
val FixedChoices.desktopScaleWait get() = 3.seconds

/** A tab's file is written this long after its last change, like its row ([FixedChoices.tabSaveDelay]): so much is lost at a hard end. At once when Plain leaves the screen, and for a form's page. */
val FixedChoices.tabStateSaveDelay get() = 500.milliseconds

/** So long the first page of a tab waits for its file. Then it comes by its address, and the file is kept until the person goes to another page there. The Keystore answers in some ms. */
val FixedChoices.tabStateReadLimit get() = 2.seconds

/**
 * So many bytes a tab's file may have. The `sessionStorage` takes 3 MB at most ([FixedChoices.pageStorageLimit], up to 3 bytes for a character), and the rest is for a list of 100
 * pages, whose addresses have no limit of their own. A longer list is written without the pages that are the farthest from the one that shows. A file that is larger all the same
 * is none of Plain's, and is not read: it could take more memory than an app has.
 */
val FixedChoices.tabStateFileLimit get() = 8_000_000L

/**
 * So long after a form was sent a load that begins at its address counts as its answer (`FormAnswers`). The engine tells the begin some ms after the request, and a busy phone
 * later. Within this time a link there counts as one too, which shows only once Plain has ended: then that page has expired.
 */
val FixedChoices.freshFormTime get() = 30.seconds

/** So long a page may take to tell its place before its tab is written without it. */
val FixedChoices.pagePlaceWait get() = 500.milliseconds

/** So long a page that has lost the camera, the microphone or the place may go on while it leads to another one: that may be a form on its way, which ends with its page. */
val FixedChoices.lostPermissionWait get() = 5.seconds

/**
 * How long Plain remembers what must not come back as a notification: a message that was read, swiped away or unsent. No push of a message lives longer
 * than 7 days, so a late one still finds it (docs/plan/05, 2.6).
 */
val FixedChoices.notificationMemory get() = 8.days

/**
 * The longest life of a damaged database of Messages that was put aside. It holds people's messages, and usually goes much sooner, when the new one has
 * everything. A week leaves room for a phone that has no network for some days.
 */
val FixedChoices.damagedStoreLife get() = 7.days

/**
 * What the pages and bookmarks of one import may take in memory before they are written. The iPhone sets no such limit; an app here has a heap of 256 MB on most
 * phones, and a made file could fill it. All of the last year's history of a person who opens 1,000 pages a day takes about a third of this, and older history
 * never gets here: Plain keeps a year.
 */
val FixedChoices.importMaxKeptBytes get() = 128L * 1024 * 1024

/**
 * What one import may read, look at and write, in bytes, each time counted again. It ends a made file that makes Plain go through it over and over: a zip whose
 * files all lie in the same place, tags that reach through one another. A real file takes less than ten times its size.
 */
val FixedChoices.importMaxWorkBytes get() = 16 * importMaxTotalBytes

/** How long a window may stand under a bare cover while Plain begins anew (`FreshStart`). After that the process has not ended, and the window is there again. */
val FixedChoices.freshStartWait get() = 5.seconds

// The phone's bar (docs/plan/03, 2.9.1).

/**
 * Some phones let their owner hide the line of gesture navigation, and may then tell apps that nothing is at the bottom edge, while a swipe up from there still goes
 * home. The bar keeps this much room there: the iPhone's `ChromeGeometry.revealEdgeMinimum`. The middle of the pill is then 40 dp above the edge, clear of a strip as
 * high as the Pixel's 32 dp. What a OnePlus or a Samsung tells was not measured yet.
 */
val FixedChoices.hiddenGestureLineInset get() = 16.0

/** How long the first layout waits for a drawing of the glass that another thread is at. It takes a few milliseconds; after this the layout makes its own. */
val FixedChoices.glassDrawingWait get() = 50.milliseconds

/** An address that was `http:` is tried over https for so long, until the server's first answer. */
val FixedChoices.httpsTryWait get() = 3.seconds

/** How long after a finger or a key a page may open something with it. */
val FixedChoices.tapWindow get() = 1.seconds

/** So many redirects of one load from outside are offered to apps. Trackers need one to three; more is a loop. */
val FixedChoices.appLinkRedirectChecks get() = 5

/** So long a host that an app took stays in Plain when another app sends it back: enough for "open in browser" there. */
val FixedChoices.appLinkReturnWindow get() = 60.seconds

/** So long the site of a picture that somebody saves or copies may be silent. */
val FixedChoices.pagePictureWait get() = 20.seconds

/** The largest picture that is saved or copied: it is held in memory for a moment. A photo of the best cameras has half of it. */
val FixedChoices.pagePictureMaxBytes get() = 64 shl 20

/** So many times in [externalAppWindow] a page may ask to open another app. */
val FixedChoices.externalAppLimit get() = 2
val FixedChoices.externalAppWindow get() = 10.seconds

/** So many windows in [popupWindow] a page may open with taps. A sign-in opens one. */
val FixedChoices.popupLimit get() = 2
val FixedChoices.popupWindow get() = 2.seconds

/** So many dialogs in [dialogWindow] a page may show. The next ones are dismissed unseen, which ends a page that does nothing else. */
val FixedChoices.dialogLimit get() = 5
val FixedChoices.dialogWindow get() = 20.seconds

/** How far a copy of an account key may go from the phone that holds it (docs/plan/04, D3). */
enum class KeyReach {
    ThisPhone,

    /** Back after a reinstall, and on a new phone that is set up from this one by cable or Wi-Fi. Never in a cloud. */
    AlsoByCable,

    /** Also in Google's cloud, but only while that copy is encrypted from end to end. */
    AlsoEncryptedCloud,
}

/** A key that was made on one of the person's phones: the iPhone's goes through iCloud Keychain. */
val FixedChoices.madeAccountKeyReach get() = KeyReach.AlsoEncryptedCloud

/**
 * How far a key goes that came by a scan (OQ-65), and the one place of it: [KeyReach.ThisPhone], [KeyReach.AlsoByCable] or
 * [KeyReach.AlsoEncryptedCloud]. The second, as on the iPhone (owner, 2026-12-29).
 */
val FixedChoices.joinedAccountKeyReach get() = KeyReach.AlsoByCable

/** Account keys that Block Store holds for Plain at most. It has 16 entries, and more than this many accounts on one phone is not what it is for. */
val FixedChoices.accountKeyBackups get() = 4

/**
 * How many profiles Plain looks at most for the mark of one that is not in its place (docs/plan/02, 2.5): each costs 1 MB and, read ten at once, about
 * 5 ms, so this is less than 100 MB and well within the limit. Past it the person signs in anew, once.
 */
val FixedChoices.profileSearchMost get() = 90
val FixedChoices.profileSearchLimit get() = 2.seconds
val FixedChoices.profileSearchAtOnce get() = 10

/** How long a pass of a profile's wipe may go without an answer (16 to 405 ms were measured), how often the wipe is tried and with what rest (docs/plan/02, 2.5). */
val FixedChoices.profileWipeTimeout get() = 10.seconds
val FixedChoices.profileWipeTries get() = 3
val FixedChoices.profileWipeRetry get() = 2.seconds

/** So long Plain is seen without a word from the engine that was told to start, before it says that the engine did not. The slowest start measured took 0.96 s,
with every core overloaded (docs/perf-log.md); the rest is room for a weak phone, and an answer after it still counts. */
val FixedChoices.engineStartLimit get() = 15.seconds

/** So long the engine has at most for all that one turn asks of it, at a start and in a clear: one pass without an answer, the rest and the beginning of a second try. */
val FixedChoices.profileWaitLimit get() = 15.seconds

/** After the engine's start, before old profiles are deleted one by one: a page that somebody waits for has mostly come by then. */
val FixedChoices.profileTidyDelay get() = 5.seconds

/** Between two of them, and since the last frame that a window drew: what moves draws, and a motion may stand for a moment. */
val FixedChoices.profileTidyRest get() = 3.seconds

/** So long after the engine's start an old private profile waits for a moment in which nobody sees its deletion. Then it goes also while a page moves. */
val FixedChoices.privateTidyLimit get() = 10.seconds

/** So long it then waits for an idle turn of the main thread, which a page that draws without a pause may never leave. Each deletion held it for 1 to 5 ms. */
val FixedChoices.privateTidyTurn get() = 200.milliseconds

/**
 * Private sessions in one run of Plain. The engine keeps every profile that it has loaded until the process ends. Each took 1.03 MB with a small page (60 of them, WebView 149, emulator), so this is about
 * 52 MB; 60 MB are the most that they may take, and the rest is for larger pages. It also keeps 27 open files
 * and 2 threads for each: about 1,650 files with all of them, where Android ends at 32,768.
 */
val FixedChoices.privateProfilesPerProcess get() = 50

/**
 * A profile's mark is written again once it is this old. The engine drops it after 400 days, and in a profile with more than 3300 cookies when nobody used it for 30; to read it is no use in that sense. Each
 * writing is a deletion and an addition, so not at every start; a month would leave nothing for the days on which Plain is not opened.
 */
val FixedChoices.profileMarkRenewal get() = 7.days

// What waits in Messages for a key or a commit. It holds what nobody has checked yet, so each number is what an honest account does not reach, and what the phone can carry
// when somebody means harm.

/** So long a chat that waits is not tried again by itself. Each try asks the server two or more questions, and what lets it go on mostly comes with a list, which tries it at once. */
val FixedChoices.messagesWaitingPause get() = 1.hours
/** Chats that one end of the queue tries. The rest has its turn at the next one, so that many of them never fill the line to the server. */
val FixedChoices.messagesWaitingTries get() = 20
/** Groups that wait without being here, for each account that put this one in, and together. Nobody is put into twenty by one person whose key is not known yet. */
val FixedChoices.messagesWaitingGroupsPerAccount get() = 20
/** Friends and strangers have rooms of their own, so that no stranger, however many accounts they make, costs a friend anything. That of the friends is the larger one. */
val FixedChoices.messagesWaitingGroupsOfFriends get() = 70
val FixedChoices.messagesWaitingGroupsOfStrangers get() = 30
/** Bytes of the envelopes that wait, for each account that sent them, and together, again in two rooms. Text is short: 4 MiB are some thousand messages. */
val FixedChoices.messagesWaitingBytesPerAccount get() = 4L shl 20
val FixedChoices.messagesWaitingBytesOfFriends get() = 24L shl 20
val FixedChoices.messagesWaitingBytesOfStrangers get() = 8L shl 20
/** What a row costs beside its envelope, so that many small ones count too. */
val FixedChoices.messagesWaitingRowBytes get() = 256L
/** Reasons that are kept, for each account, of envelopes that show nowhere. They tell a repeat apart; after so many the rest is only counted. */
val FixedChoices.messagesFailuresPerAccount get() = 1000
/** Deletions that are kept of groups that never began here. Only the account's own phones write one, and nobody deletes that many groups before they arrive. */
val FixedChoices.messagesDeletionsNotHere get() = 1000

/**
 * How far the words of a row of tiles or chips of the page sheet shrink, all alike, before one is cut. Many Android phones are 360 dp wide, 15 less than the narrowest
 * iPhone: "Guardar paquete" and its four neighbours need 0.93 there.
 */
val FixedChoices.pageSheetChipScale get() = 0.85f

/** The pictures of tabs have so many pixels for each dp of `thumbnailWidth`: the pixels of a dense screen on a card. */
val FixedChoices.tabPicturePixelsPerDp get() = 3.0

/** Of a hundred, in the file: nothing is seen of the loss at the size of a card. */
val FixedChoices.tabPictureQuality get() = 70

/** A picture of 32 by 32 averages in which no channel is further than this from the first is one colour. It is more than the noise of making it small, and far less than any line of text. */
val FixedChoices.blankPictureTolerance get() = 6

/** Of a page that drew itself for its picture, so little may be something else than one colour, and it still tells nothing: the buttons over a map that is missing. A title and two lines are more. */
val FixedChoices.drawnPictureShare get() = 0.05

/** About eight pictures of tabs at 5 MB each. The others come back from their files. */
val FixedChoices.tabPictureMemoryBytes get() = 40L shl 20

/** So many files of tabs are decoded at a time: a gallery that opens asks for up to 16 at once. */
val FixedChoices.tabPictureReaders get() = 4

/** So long the picture of a page may take. After it the tab keeps the one before. */
val FixedChoices.tabPictureWait get() = 400.milliseconds

/** So many frames after a change of tabs a copy of the window is of the tab that stands there. Two: Android says "drawn" also of a frame that it left out. */
val FixedChoices.tabPictureFrames get() = 2

/** So many letters of the hosts under a tracker's name are there at most, about forty hosts: a page can ask hundreds, and all of them are laid out before the sheet shows. */
val FixedChoices.trackerHostsShown get() = 1000

/** How long the caret of a field in Compose is there, and then away. Android's own fields, the address among them, take the same half second. */
val FixedChoices.caretBlink get() = 500.milliseconds

/**
 * Whether an allowed site's pop-up opens by itself also when it leads to another site. It goes there from an empty page, so that server takes it for what it is, another site's wish, and keeps back what it
 * keeps for the person's own. That rests on the engine: `WebViewHeldPopupsTests` looks at it in each new WebView. If one fails, false: such a pop-up is then held back and told.
 */
val FixedChoices.popupsLeadAnywhere get() = true

/**
 * A wide window shows the gallery's grid from this height on, a lower one the cascade. iOS gives a phone on its side a regular width only on its largest phones: 440 points high, while those of up
 * to 420 stay compact.
 */
val FixedChoices.galleryGridHeight get() = 430.0

/**
 * The page behind the tab gallery's regular cards, as iOS's thin dark material makes it: blurred by this many dp, with colours this many times as strong, of which this
 * share is left over a grey of so many steps of 255. Measured on pictures of the iPhone, by day and by night: they come within one step on average.
 */
val FixedChoices.galleryGroundBlur get() = 30.0
val FixedChoices.galleryGroundSaturation get() = 1.4
val FixedChoices.galleryGroundShare get() = 0.366
val FixedChoices.galleryGroundGrey get() = 31.0

/** Windows whose last page is kept for the next start. Android tells of no window that went while Plain was not running, so the oldest records go. */
val FixedChoices.launchWindows get() = 25

/** An answer of Android's that comes sooner is its own: no person reads and taps so fast. On emulators a silent one was over in 17 to 73 ms. */
val FixedChoices.androidQuestionShortest get() = 300.milliseconds

/** The splash's cover goes this long after its expected end at the latest, whatever its player says. */
val FixedChoices.splashPatience get() = 500.milliseconds
/** The phone's recogniser says what languages it has, or nothing at all. After this long the microphone goes by what is known: a tap on it finds out. */
val FixedChoices.dictationAnswerWait get() = 2.seconds
/** A download of a language that says nothing for so long may have died unheard: a tap may ask for it again. One that still runs is not loaded twice, for Android then knows of it. */
val FixedChoices.dictationDownloadWait get() = 2.minutes

// A file that a form may have brought is not asked for again, because Plain could only ask by GET.

/** So long a form of the page itself keeps files back when nothing tells of its answer. A server that needs longer for a page is rare. */
val FixedChoices.downloadFormWaitMain get() = 60.seconds
/** The same for a form of a frame, of which the engine says less: pages with advertisements send them all the time, and an ordinary file must not wait for them. */
val FixedChoices.downloadFormWaitFrame get() = 5.seconds
/** The engine may tell of the file only after it has said that the form brought no page. */
val FixedChoices.downloadFormGrace get() = 1.seconds
/** Forms on their way, and addresses that were last asked for by one, that a tab remembers. More at a time is no person's doing. */
val FixedChoices.downloadFormsKept get() = 64
/** Loads that are over or were led on, and whose file may still come after the next one has begun. Each waits for a second at most. A file comes some milliseconds after the end of its load, and no page begins so many in between. */
val FixedChoices.downloadWaysKept get() = 32

/** So long a page's link may name its file, which comes only when the server has answered. After that the address names it. */
val FixedChoices.downloadNameWait get() = 30.seconds
/** So long the app waits for a page to say that name. A busy page does not answer, and a person who has tapped sees nothing of the download until then. After that the address names the file. */
val FixedChoices.downloadNameAnswer get() = 1.seconds
/** So many documents of a page are asked for it, the page itself first. Each question is a turn of the main thread, and a page with more frames that could mean the same file is no ordinary one. */
val FixedChoices.downloadNameFrames get() = 32
/** Links with a name that a document remembers. A page that starts more at once has the first ones named by their addresses. */
val FixedChoices.downloadNamesKept get() = 64
/**
 * So much of what a page made itself is held beside its largest file: from the click until the app asks for it, and once more for those that wait for their turn. One file is held whatever its
 * size, for the page had room for it. Some hundred photos fit in, and a phone with little memory keeps the page. What is past it, or past [downloadNamesKept], is read at its address, if the
 * page has not let go of that.
 */
val FixedChoices.downloadMadeBytes get() = 256L shl 20
/** Of a longer name or address the first and the last half of so many letters count: a `data:` address can hold megabytes, and the name of a file has 200 bytes at most. */
val FixedChoices.downloadNameLetters get() = 4_096
/** So much of an address counts where a file is matched with the load or the form that led to it. Ordinary ones are far shorter, and an engine takes some of two million letters. */
val FixedChoices.downloadAddressLetters get() = 65_536

/** A download that brings nothing for so long has failed. There is no limit for all of it. As WebKit has it. */
val FixedChoices.downloadIdle get() = 60.seconds
/** So many come at a time, and the others wait for their turn: more share the same line and are there no sooner, and a page can ask for hundreds. As many as Messages loads at once. */
val FixedChoices.downloadsAtOnce get() = 3
/** The most of a page's own file that goes through the main thread at once: a frame has room for it, and a large file still comes at the speed of the disk of an old phone. */
val FixedChoices.downloadPieceBytes get() = 256 shl 10
/** The list tells how far a download is once in this time: more often nobody reads a number, and each time the row is drawn. */
val FixedChoices.downloadProgressPause get() = 500.milliseconds
/** The notification of files that run comes after this long: one that is there sooner would only flash. Android wants it within ten seconds. */
val FixedChoices.downloadNoticeDelay get() = 1.seconds
/** Whether Android may show notices is asked at the first download that still runs after this. One that is done sooner needs no notice, and the question would lie over the word that it has come. */
val FixedChoices.downloadQuestionDelay get() = hapticDownloadStartDelay

/** Plain is AGPL-3.0, so its source is always one tap away: this app's own. */
val FixedChoices.sourceURL get() = "https://github.com/theabecaster/plainbrowser-android"

/** The arrow waits so long for the page to say whether it takes a pull, which WebView does not hand over. Then it does: a page that hangs costs a tenth of a second. */
val FixedChoices.pullAnswerLongest get() = 100.milliseconds

/** As the phone bar's side buttons fade with the page's scroll, their signs go evenly and their glass and the glow under it together keep this much until the last moment. With it they cover as much of a page as the iPhone's, measured at six places. */
val FixedChoices.barGlassKeeps get() = 0.68

/** TalkBack says how many matches there are once the count has rested this long, and not at each letter. */
val FixedChoices.findSaidAfter get() = 1.seconds

/** The words of before are sought once the keyboard stands, for the match has to be over it. Where none comes, a keyboard on the desk for one, after this. */
val FixedChoices.findWaitsForKeyboard get() = 500.milliseconds
