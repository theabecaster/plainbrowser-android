package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.storage.BrowsingDataClearer
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.ClearedElsewhere
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.SiteChoices
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.otherProfiles
import com.plainbrowser.engine.web.UnseenWork
import java.io.File
import java.io.IOException
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Clear History and Data takes that lives on the main thread, and is called there. */
internal interface ClearedInMemory {
    suspend fun launchRecords()

    /** The downloads that have ended, and what was chosen for sites in a private session that is open. */
    suspend fun copies()

    /** Returns the profiles that are not clear. */
    suspend fun websites(profiles: Set<ProfileID>, end: Instant?, raise: suspend () -> Boolean): Set<ProfileID>
}

/**
 * Clear History and Data as the app has it. One for the process.
 *
 * @param settleVisits once it returns, no visit from before is still on its way
 * @param deletePicture as `Pictures.clearCopied`
 * @param work keeps Plain from ending itself meanwhile
 */
internal class ClearOfApp(
    private val databases: Databases, choices: SiteChoices, suggestion: SuggestionNotes, private val generation: ClearGeneration, private val files: TabStateFiles, private val memory: ClearedInMemory,
    private val settleVisits: suspend () -> Unit, private val deletePicture: (Instant?) -> Unit, private val work: UnseenWork, private val main: CoroutineDispatcher = Dispatchers.Main, folder: () -> File,
) {
    private val elsewhere = ClearedElsewhere(
        otherProfiles = { databases.main().otherProfiles() },
        // Plain fetches no icon of a site yet. Whoever builds that stops it here, and begins again in the last one.
        stopIconFetches = {},
        clearLaunchRecords = { withContext(main) { memory.launchRecords() } },
        // At a later start there are none of before, and a file that came since keeps its row.
        forgetCopies = { end -> if (end == null) withContext(main) { memory.copies() } },
        clearWebsiteData = { profiles, end -> withContext(main) { memory.websites(profiles, end, ::raises) } },
        rewriteTabFiles = {
            files.flush()
            files.clearSiteData()
        },
        // Site Comments and the account come with their own steps, and with them what they keep here.
        eraseHearts = {},
        clearCommentMentions = {},
        forgetAppealWords = {},
        deleteCopiedPicture = { end -> withContext(Dispatchers.IO) { deletePicture(end) } },
        fetchIconsAgain = {},
    )
    private val clearer = BrowsingDataClearer(databases, choices, suggestion, generation, elsewhere, folder = folder)

    private suspend fun raises() = try {
        generation.raise()
        true
    } catch (_: IOException) { false }

    /** False when something is left. */
    suspend fun clear(): Boolean = withContext(main) {
        work.begins(this@ClearOfApp)
        try {
            settleVisits()
            clearer.clear()
        } finally { work.ends(this@ClearOfApp) }
    }

    /** As [BrowsingDataClearer.finishAtStart]: no page loads before it returns. */
    suspend fun finishAtStart() { clearer.finishAtStart() }

    suspend fun forgetSuggestion() = clearer.forgetSuggestion()
}
