package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.LinkMenuItem
import com.plainbrowser.core.browsercore.LinkMenuRules
import com.plainbrowser.core.browsercore.LinkTracking
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.WebSource

/** What the shell does for a line of the menu. Main thread. */
interface LinkMenuHost {
    /** @param how one of the lines that open. The address is as the page wrote it */
    fun open(address: String, how: LinkMenuItem, from: EngineTab)
    fun copyLink(address: String, from: EngineTab)
    fun share(address: String, from: EngineTab)
    fun download(address: String, from: EngineTab)

    /** @return the phone has it: in its pictures, or on its clipboard */
    suspend fun save(picture: PagePicture): Boolean
    suspend fun copy(picture: PagePicture, from: EngineTab): Boolean
}

/** Whoever ends the process by itself has to know what goes on without a window. */
interface UnseenWork {
    fun begins(work: Any)
    fun ends(work: Any)
}

/**
 * The menu of a long press on a link or a picture (docs/plan/02, WE-040). How it looks is the shell's; its lines are [LinkMenuRules]'. Main thread.
 *
 * What goes to other people, a copy or a share, is without the parameters that follow them. What opens is as the page wrote it, as on the iPhone.
 */
class LinkMenu(private val host: LinkMenuHost, private val pictures: PagePictures, private val work: UnseenWork, private val group: (EngineTab) -> ClientGroup) {
    /** @return whether it went well, for the word that the shell says to [LinkMenuItem.CopyLink], [LinkMenuItem.SaveImage] and [LinkMenuItem.CopyImage] */
    suspend fun perform(item: LinkMenuItem, on: PressedElement, tab: EngineTab): Boolean {
        when (item) {
            LinkMenuItem.OpenInNewTab, LinkMenuItem.OpenInPrivateTab, LinkMenuItem.OpenInBackground, LinkMenuItem.OpenInOtherPane, LinkMenuItem.OpenInNewWindow ->
                host.open(on.link ?: return false, item, tab)
            LinkMenuItem.CopyLink -> host.copyLink(LinkTracking.cleaned(on.link ?: return false, LinkTracking.Use.Sharing), tab)
            LinkMenuItem.Share -> host.share(LinkTracking.cleaned(on.link ?: return false, LinkTracking.Use.Sharing), tab)
            LinkMenuItem.DownloadFile -> host.download(on.link ?: return false, tab)
            LinkMenuItem.SaveImage, LinkMenuItem.CopyImage -> {
                val picture = Any()
                work.begins(picture)
                return try { keep(item, on, tab) } finally { work.ends(picture) }
            }
        }
        return true
    }

    private suspend fun keep(item: LinkMenuItem, on: PressedElement, tab: EngineTab): Boolean {
        val address = LinkMenuRules.fetchableImage(on.image) ?: return false
        val source = tab.source() ?: return false
        val picture = pictures.fetch(address, group(tab), WebSource(source.address, source.userAgent, cookies = source.cookies)) ?: return false
        return if (item == LinkMenuItem.SaveImage) host.save(picture) else host.copy(picture, tab)
    }
}
