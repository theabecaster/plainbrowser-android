package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.EmptyFieldContent
import com.plainbrowser.core.storage.emptyFieldChanges
import com.plainbrowser.core.storage.emptyFieldContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * @param settle writes what the pages told: else the one of a moment ago would be missing. False: it is not written
 * @param database null: the profile was deleted
 */
internal class EmptyFieldOfProfile(private val settle: suspend (ProfileID) -> Boolean, private val database: suspend (ProfileID) -> AppDatabase?) : EmptyFieldReads {
    override suspend fun content(profile: ProfileID): EmptyFieldContent? {
        check(settle(profile)) { "visits are not written" }
        return database(profile)?.emptyFieldContent()
    }

    override fun changes(profile: ProfileID): Flow<Unit> = flow { database(profile)?.let { emitAll(it.emptyFieldChanges()) } }

    override fun deletes(profile: ProfileID): Flow<Unit> = flow { database(profile)?.let { emitAll(it.history.deletes.drop(1).map {}) } }
}
