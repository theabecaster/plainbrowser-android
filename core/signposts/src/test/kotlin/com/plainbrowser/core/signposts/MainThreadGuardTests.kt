package com.plainbrowser.core.signposts

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MainThreadGuardTests {
    @AfterEach fun open() = MainThreadGuard.uninstall()

    @Test fun onTheMainThreadItThrows() {
        MainThreadGuard.install { true }
        assertThrows(IllegalStateException::class.java) { MainThreadGuard.check() }
    }

    @Test fun onAnotherThreadItDoesNot() {
        MainThreadGuard.install { false }
        assertDoesNotThrow { MainThreadGuard.check() }
    }

    /** A release build installs nothing. */
    @Test fun withoutAnInstallItIsAnEmptyCall() {
        assertDoesNotThrow { MainThreadGuard.check() }
    }

    /** The app and its backup agent both install it. */
    @Test fun aSecondInstallDoesNothing() {
        MainThreadGuard.install { true }
        MainThreadGuard.install { false }
        assertThrows(IllegalStateException::class.java) { MainThreadGuard.check() }
    }
}
