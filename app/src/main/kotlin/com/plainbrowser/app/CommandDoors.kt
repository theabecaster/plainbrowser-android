package com.plainbrowser.app

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Idna
import com.plainbrowser.core.browsercore.doorAddressLimit
import com.plainbrowser.core.browsercore.savedTextLimit
import com.plainbrowser.core.browsercore.uuidOrNull
import com.plainbrowser.core.shared.HostNames
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.shared.PlainLink
import com.plainbrowser.core.shared.PlainRow

private fun plainLinks(scheme: String, isDebugBuild: Boolean) = PlainLink(scheme, HostNames(Idna::toAscii), isDebugBuild)

/** Asked before anything of it is read. */
private fun isShort(address: String) = address.length <= FixedChoices.doorAddressLimit

/**
 * What the door for all takes: web pages, and this build's own links. Whoever knocks may be hostile, and is never the person who asks for Plain: that
 * is known only of what comes through [RowDoor].
 */
class OpenDoor(scheme: String, isDebugBuild: Boolean) {
    private val links = plainLinks(scheme, isDebugBuild)
    fun command(address: String?): PlainCommand? =
        address?.takeIf(::isShort)?.let(links::command).let { if (it is PlainCommand.Open) it.copy(from = LinkOrigin.OtherApp) else it }
}

/** What the door that only Plain can open takes: the rows that Plain made, and the links of its widgets, tiles and fixed shortcuts. No web page by itself. */
class RowDoor(scheme: String, isDebugBuild: Boolean) {
    private val links = plainLinks(scheme, isDebugBuild)
    fun command(address: String?): PlainCommand? = when {
        address == null || !isShort(address) -> null
        address.startsWith("${links.scheme}:", ignoreCase = true) -> links.command(address)
        else -> PlainRow.parse(address)
    }
}

/**
 * A door of Plain (docs/plan/01, 2.3, "Two doors, one queue"). It reads the address of a VIEW intent and nothing else: no extra, no type, no clip, no
 * referrer. It shows nothing and answers nothing. What it does not take ends here, without a window and without a word. [DoorKeeper] ends it.
 */
abstract class Door : Activity(), OneDoor {
    private val keeper get() = (application as PlainApplication).services.doorKeeper

    protected abstract fun command(address: String?): PlainCommand?

    final override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keeper.opened(this)
        if (savedInstanceState == null) take(intent)
    }

    /** The next one came before this door was gone, perhaps before it was made, perhaps as it had just ended. */
    final override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** Android has handed over by now what came before the door was made. */
    final override fun onResume() {
        super.onResume()
        keeper.resumed(this)
    }

    final override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        keeper.topChanged(this, isTopResumedActivity)
    }

    final override fun onPause() {
        keeper.paused(this)
        super.onPause()
    }

    final override fun onDestroy() {
        keeper.closed(this)
        super.onDestroy()
    }

    final override fun leave() = finishAndRemoveTask()

    private fun take(intent: Intent) {
        val isNew = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        if (isNew && intent.action == Intent.ACTION_VIEW) intent.dataString.let { address -> keeper.brought { command(address) } }
    }
}

/** A door's task is no window. */
internal val doors = setOf(RouterActivity::class.java.name, RowRouterActivity::class.java.name)

/** Neither is that of the card in another app's share sheet, which brings no command. */
internal val noWindows = doors + ShareActivity::class.java.name

/** Open to every app: Plain is a browser. */
class RouterActivity : Door() {
    override fun command(address: String?) = OpenDoor(BuildConfig.LINK_SCHEME, BuildConfig.DEBUG).command(address)
}

/** Not exported. A PendingIntent, a tile, a widget and a shortcut of Plain's reach it, because Android starts them as Plain. */
class RowRouterActivity : Door() {
    override fun command(address: String?) = RowDoor(BuildConfig.LINK_SCHEME, BuildConfig.DEBUG).command(address)
}

/**
 * The copy of a command in the intent that opens a new window, for one case: the process dies before the window took it from the queue. Android keeps the
 * intent in its memory for as long as the task is there, and writes no extras to disk.
 *
 * So it holds the address of a web link, its id and who asked, and exists for no other command: nothing of an account, no chat, no word of a search. A task that comes
 * back gets none, because its window may be private. A new one never is.
 */
object CommandCopy {
    private const val ID = "plain.delivery"
    private const val ADDRESS = "plain.address"
    private const val ORIGIN = "plain.origin"

    /** An address longer than this goes without: all that an app hands to Android at once has a limit. */
    fun address(command: PlainCommand): String? = (command as? PlainCommand.Open)?.url?.takeIf { it.length <= FixedChoices.savedTextLimit }

    fun write(delivery: Delivery, intent: Intent) {
        val address = address(delivery.command) ?: return
        intent.putExtra(ID, "${delivery.id}").putExtra(ADDRESS, address).putExtra(ORIGIN, (delivery.command as PlainCommand.Open).from.name)
    }

    /**
     * Any app may start the launcher's alias with extras, so they count only in an intent that names the Activity itself, which is not exported. A window
     * that comes back has done with its link.
     */
    fun counts(name: String?, isRestored: Boolean, isFromRecents: Boolean) = name == BrowserActivity::class.java.name && !isRestored && !isFromRecents

    fun read(intent: Intent, isRestored: Boolean): Delivery? {
        if (!counts(intent.component?.className, isRestored, intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)) return null
        val id = intent.getStringExtra(ID)?.let(::uuidOrNull) ?: return null
        val origin = LinkOrigin.entries.firstOrNull { it.name == intent.getStringExtra(ORIGIN) } ?: return null
        return Delivery(PlainCommand.Open(intent.getStringExtra(ADDRESS) ?: return null, origin), id, isCopy = true)
    }
}

/** Android's part of a command. */
class TaskOpener(private val context: Context, private val door: () -> Door? = { null }) : WindowOpener {
    private val tasks get() = context.getSystemService(ActivityManager::class.java).appTasks

    /** By the window itself: after `moveToFront` Back would lead to the home screen, not to the app that had the link. */
    override fun bringForward(window: OpenWindow) = tasks.any { it.info?.taskId == window.getTaskId() }.also { if (it) window.comeForward() }

    /**
     * Android's reference does not say in which order it lists an app's tasks; its source has the newest first. A phone that does it otherwise brings back
     * another window of Plain's, and the command runs there, once.
     */
    override fun wakeNewest() = tasks.any { task -> task.info?.baseIntent?.component?.let(::isWindow) == true && task.comes() }

    /**
     * From the door that brought it, though that has just ended. Android 15 and later refuse a new task, without a word, when nobody is named who asks, the
     * app has nothing on the screen yet and only the home screen is there. A door that Android has not shown yet is nothing on the screen; one that asks
     * itself is let through, ended or not (`BackgroundActivityStartController.checkActivityAllowedToStart`).
     */
    override fun openNew(delivery: Delivery) {
        val intent = Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        CommandCopy.write(delivery, intent)
        (door() ?: context).startActivity(intent)
    }

    /**
     * The window may come over a new door before Android has made it. Then the door stands behind the window with its link, and nobody would see to it: it
     * comes forward once more, hands over and goes.
     */
    fun openDoors() = tasks.forEach { task -> if (task.info?.baseIntent?.component?.className.orEmpty() in doors) task.comes() }

    // A task may go between the list and its own answer.
    private val ActivityManager.AppTask.info get() = try { taskInfo } catch (_: IllegalArgumentException) { null }
    private fun ActivityManager.AppTask.comes() = try { moveToFront(); true } catch (_: IllegalArgumentException) { false }

    /** The first intent of a task names the Activity or one of its aliases, perhaps the icon of before, which is turned off now. */
    private fun isWindow(first: ComponentName): Boolean {
        val name = BrowserActivity::class.java.name
        if (first.className == name) return true
        return try {
            context.packageManager.getActivityInfo(first, PackageManager.ComponentInfoFlags.of(PackageManager.MATCH_DISABLED_COMPONENTS.toLong())).targetActivity == name
        } catch (_: PackageManager.NameNotFoundException) { false }
    }
}
