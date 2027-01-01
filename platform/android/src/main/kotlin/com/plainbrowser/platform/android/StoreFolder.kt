package com.plainbrowser.platform.android

import android.content.Context
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.shared.SharedFavoritesFile
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File

/** Plain's own folder, for the databases: `filesDir/Plain`, or that of an isolated run (docs/plan/04, D9). Asking for it already reads the disk. */
fun storeFolder(context: Context): File {
    MainThreadGuard.check()
    return TestIsolation.folder("Plain") ?: context.filesDir.resolve("Plain")
}

/** For what the first frame of the next launch shows: addresses and pictures of pages, so never in a backup. */
fun launchFolder(context: Context): File = phoneFolder(context).resolve("Launch")

/** The dates of the default-browser reminder. Not in [launchFolder], which Clear History and Data empties. */
fun reminderFile(context: Context): File = phoneFolder(context).resolve("Reminder")

/** The favorites for the widget: the app writes them here and the widget reads them here. */
fun widgetFavorites(context: Context): SharedFavoritesFile {
    MainThreadGuard.check()
    return SharedFavoritesFile.of { context.filesDir }
}

/** For the copies of the files that an import reads. Gone after it; `ImportReader.clear` deletes what an ended process left. */
fun importFolder(context: Context): File {
    MainThreadGuard.check()
    return TestIsolation.folder("Import") ?: context.cacheDir.resolve("import")
}

/** Above the folders of [HandedFiles]. */
internal fun handedFolder(context: Context): File {
    MainThreadGuard.check()
    return handedFolderOnAnyThread(context)
}

/** For [HandedFiles] alone, which Android calls on the thread of whoever reads. */
internal fun handedFolderOnAnyThread(context: Context): File = TestIsolation.folder("Handed") ?: context.cacheDir

/** For what holds for this phone alone and must never come back on another one. Asking for it already reads the disk. */
internal fun phoneFolder(context: Context, isolated: File? = isolatedPhoneFolder()): File {
    MainThreadGuard.check()
    return isolated ?: context.noBackupFilesDir.resolve("Plain")
}

/** An isolated run may be told to begin empty, and some of this is read before any store. */
internal fun isolatedPhoneFolder(): File? {
    MainThreadGuard.check()
    TestIsolation.prepare()
    return TestIsolation.folder("Phone")
}

/** What an account of Messages keeps on this phone, one folder for each server (docs/plan/05, MS-176). Signing out empties it, so nothing else may lie in it. */
fun messagesFolder(context: Context, isDevServer: Boolean): File = phoneFolder(context).resolve(if (isDevServer) "Messages.dev" else "Messages")

/** The last sample of the server's clock. On another phone it would be wrong and could not be told from its own (docs/plan/05, MS-618). */
fun serverClockFile(context: Context, isDevServer: Boolean): File = phoneFolder(context).resolve(if (isDevServer) "server-clock.dev" else "server-clock")

/** For the secrets of Messages, sealed. No backup and no move to another phone takes them along (docs/plan/05, 2.3). */
fun secretsFolder(context: Context): File = phoneFolder(context).resolve("Keys")

/** What brings each regular tab back, sealed. */
fun tabStateFolder(context: Context): File = phoneFolder(context).resolve("TabState")

/** For the small notes that must never come back on another phone: the clear generation and the losses of keys. */
fun phoneNotesFolder(context: Context): File = phoneFolder(context)

/** Which profile of the engine is whose (docs/plan/02, 2.5). The engine's own folders stay on this phone too: elsewhere this would look for what cannot be there. */
fun engineNoteFolder(context: Context): File = phoneFolder(context).resolve("Engine")

/** For what was not sent when somebody signed out, and for deletions that are owed. Another phone must never send or erase for this one (docs/decisions.md, E15). */
fun owedFolder(context: Context): File = phoneFolder(context).resolve("Owed")
