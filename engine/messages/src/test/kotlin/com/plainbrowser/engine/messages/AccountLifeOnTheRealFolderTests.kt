package com.plainbrowser.engine.messages

/** All of [AccountLifeTests] once more with [StoreFolder], its database and [StoreAccountFolder]. */
class AccountLifeOnTheRealFolderTests : AccountLifeTests() {
    override val isReal get() = true
}
