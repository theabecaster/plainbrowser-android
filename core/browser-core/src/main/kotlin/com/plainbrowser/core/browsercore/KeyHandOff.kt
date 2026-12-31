package com.plainbrowser.core.browsercore

/**
 * Hands the keyboard's keys on after a surface that held them has left (iOS: `passKeysOn`, `handOffKeys` and `KeyHandoff` in
 * ShellUI/BrowserViewController+KeyCommands.swift). That costs time, so it waits for the turn after the change; a key that comes sooner runs it first
 * and so never reaches what has left. One for each window: Android sends a key to one window. Main thread.
 *
 * @param nextTurn runs what it is given in the main thread's next turn
 */
class KeyHandOff(private val nextTurn: (() -> Unit) -> Unit) {
    private var waiting: (() -> Unit)? = null

    /** A later one takes the place of one that still waits. */
    fun passOn(act: () -> Unit) {
        val isAsked = waiting != null
        waiting = act
        if (!isAsked) nextTurn { settle() }
    }

    /** Called before each key goes out. @return whether one was waiting */
    fun settle(): Boolean {
        val act = waiting ?: return false
        waiting = null
        act()
        return true
    }
}
