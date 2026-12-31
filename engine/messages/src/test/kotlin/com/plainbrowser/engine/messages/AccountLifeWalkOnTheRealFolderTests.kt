package com.plainbrowser.engine.messages

/** The walks of [AccountLifeWalkTests] with [StoreFolder], its database and [StoreAccountFolder]. */
class AccountLifeWalkOnTheRealFolderTests : AccountLifeWalkTests() {
    override val isReal get() = true
}
