package com.plainbrowser.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import org.junit.Test
import org.junit.runner.RunWith

/** A shortcut of Plain's on the home screen reaches the closed door. It changes the home screen: `scripts/link-router-phone.sh` runs it on an emulator alone. */
@RunWith(AndroidJUnit4::class)
class PinnedShortcutTest {
    /** Looks through the tree itself: Android's own search by text finds nothing in the launcher of API 37 (seen 2026-12-29). */
    private fun tap(text: String) = checkNotNull(waitFor {
        automation.clearCache()
        all(automation.rootInActiveWindow).filter { says(it) == text }.firstNotNullOfOrNull { node ->
            generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
        }?.takeIf { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    }) {
        "nothing to tap that says \"$text\", but: " + all(automation.rootInActiveWindow).filter { says(it) != null }.map { node ->
            "${says(node)} in ${generateSequence(node) { it.parent }.map { "${it.className}${if (it.isClickable) " (a button)" else ""}" }.toList()}"
        }
    }

    /** It runs on an emulator alone, so nobody's words are in it. */
    private fun says(node: AccessibilityNodeInfo) = (node.text ?: node.contentDescription)?.toString()

    private fun all(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (node == null) emptyList() else listOf(node) + List(node.childCount, node::getChild).flatMap(::all)

    @Test fun aPinnedShortcutComesThrough() {
        val noted = ArrayList<String>()
        val window = launch()
        onMain { val before = TestIsolation.noted; TestIsolation.noted = { noted += it; before?.invoke(it) } }
        val context = instrumentation.targetContext
        val shortcut = ShortcutInfo.Builder(context, "heron").setShortLabel("Heron").setIcon(Icon.createWithResource(context, context.applicationInfo.icon))
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse("plain-row://tag/1/open/notices//"), context, RowRouterActivity::class.java)).build()
        check(onMain { window.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut, null) })
        tap("Add to home screen")
        check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        // The launcher's own sheet has the shortcut's name on it too, and stands for a moment after Home. A tap there opens nothing.
        eventually("the sheet has gone") {
            automation.clearCache()
            val said = all(automation.rootInActiveWindow).mapNotNull(::says)
            true.takeIf { !window.hasWindowFocus() && "Heron" in said && "Add to home screen" !in said }
        }
        tap("Heron")
        eventually("the command") { true.takeIf { "command openMessages" in noted } }
        eventually("the window is back") { true.takeIf { window.hasWindowFocus() } }
        window.end()
    }
}
