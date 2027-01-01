package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabSplit
import com.plainbrowser.core.storage.SealedFiles.Answer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What one file of private tabs holds: the tabs of every window. In which window each is stands in its row. It never changes, so any thread can put it into bytes. */
internal class KeptPrivateTabs(val tabs: List<TabEntry>, val splits: List<TabSplit> = emptyList(), val states: Map<TabID, TabRestorationState> = emptyMap())

/** The disk of [PrivateTabsFiles]. Every step is on the disk when it returns, and off the main thread. */
internal interface PrivateTabsDisk {
    suspend fun read(number: Int): Answer<KeptPrivateTabs>
    suspend fun write(number: Int, kept: KeptPrivateTabs)

    /** The files that are there. */
    suspend fun numbers(): Set<Int>
    suspend fun delete(number: Int)

    /** Gets a key ready while the phone is unlocked. */
    suspend fun prepare()

    /** Takes away keys, and what a write that was cut short left. */
    suspend fun tidy()
}

/** The real one. */
internal class SealedPrivateTabs(private val sealed: SealedFiles) : PrivateTabsDisk {
    override suspend fun read(number: Int) = sealed.read(name(number), decode = ::decode)

    /** What may stand there under this number is nobody's: no row names it. */
    override suspend fun write(number: Int, kept: KeptPrivateTabs) =
        sealed.write(name(number), withContext(Dispatchers.Default) { encode(kept) }, replacesUnread = true)

    override suspend fun numbers() = sealed.names().mapNotNullTo(HashSet()) { it.removePrefix(NAME).toIntOrNull() }
    override suspend fun delete(number: Int) = sealed.delete(name(number))

    override suspend fun prepare() = sealed.prepare()
    override suspend fun tidy() = sealed.tidy()

    private fun encode(kept: KeptPrivateTabs) = ByteWriter(FORM).apply {
        list(kept.tabs) { tab ->
            id(tab.id)
            text(checkNotNull(tab.url))
            optional(tab.title, ::text)
            time(tab.createdAt)
            time(tab.lastActiveAt)
            optional(kept.states[tab.id]) { state(it) }
        }
        list(kept.splits) { split ->
            id(split.id)
            split.tabs.forEach(::id)
            int(split.focused)
        }
    }.toByteArray()

    private fun decode(content: ByteArray): KeptPrivateTabs? = ByteReader.read(content, FORM) {
        val states = HashMap<TabID, TabRestorationState>()
        val tabs = list {
            val tab = id()
            val entry = TabEntry(id = tab, url = text(), title = optional(::text), isPrivate = true, createdAt = time(), lastActiveAt = time())
            optional { state() }?.let { states[tab] = it }
            entry
        }
        KeptPrivateTabs(tabs, list { TabSplit(id(), listOf(id(), id()), int()) }, states)
    }

    internal companion object {
        private const val FORM = 1
        private const val NAME = "tabs-"

        fun name(number: Int) = "$NAME$number"
    }
}
