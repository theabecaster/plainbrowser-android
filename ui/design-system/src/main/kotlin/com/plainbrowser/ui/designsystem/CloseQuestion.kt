package com.plainbrowser.ui.designsystem

/** Asks before several tabs close: one answer, which names what goes, and a touch beside it is No. */
fun closeQuestion(answer: String, id: String, close: () -> Unit) =
    Menu.asking(null, null, listOf(MenuItem.Action(answer, id = id, isDestructive = true, action = close)))
