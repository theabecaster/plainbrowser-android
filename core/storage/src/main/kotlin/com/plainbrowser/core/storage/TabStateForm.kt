package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.EngineState
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ScrollPlace
import com.plainbrowser.core.browsercore.TabRestorationState

internal fun ByteWriter.state(state: TabRestorationState) {
    optional(state.address, ::text)
    optional(state.title, ::text)
    optional(state.scroll) { double(it.x); double(it.y); double(it.contentHeight) }
    list(state.entries) { entry ->
        text(entry.address)
        optional(entry.title, ::text)
        int(entry.kind.number)
    }
    int(state.current)
    optional(state.storage) { text(it.address); text(it.values) }
    optional(state.engine) { text(it.version); bytes(it.bytes) }
}

internal fun ByteReader.state() = TabRestorationState(
    address = optional(::text),
    title = optional(::text),
    scroll = optional { ScrollPlace(double(), double(), double()) },
    entries = list {
        PageEntry(text(), optional(::text), int().let { number -> requireNotNull(PageEntry.Kind.entries.find { it.number == number }) })
    },
    current = int(),
    storage = optional { PageStorage(text(), text()) },
    engine = optional { EngineState(text(), bytes()) },
).also { require(it.entries.isEmpty() || it.current in it.entries.indices) }
