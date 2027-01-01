package com.plainbrowser.app

import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Favorite
import com.plainbrowser.core.storage.favorites
import com.plainbrowser.core.storage.favoritesChanges
import com.plainbrowser.core.storage.moveFavorite
import com.plainbrowser.core.storage.removeFavorite
import com.plainbrowser.core.storage.renameFavorite
import com.plainbrowser.ui.feature.sheets.FavoritesStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** @param database null: the profile was deleted, and has no favorites */
internal class FavoritesOfProfile(private val database: suspend () -> AppDatabase?) : FavoritesStore {
    override suspend fun favorites(): List<Favorite> = database()?.favorites().orEmpty()
    override suspend fun rename(id: Long, title: String) { database()?.renameFavorite(id, title) }
    override suspend fun remove(id: Long) { database()?.removeFavorite(id) }
    override suspend fun move(id: Long, after: List<Long>) { database()?.moveFavorite(id, after) }
    override fun changes(): Flow<Unit> = flow { database()?.let { emitAll(it.favoritesChanges().map {}) } }
}
