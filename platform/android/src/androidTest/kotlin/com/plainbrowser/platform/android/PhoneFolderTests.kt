package com.plainbrowser.platform.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.TestIsolation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What must never reach another phone lies where no backup and no move looks: the system leaves `noBackupFilesDir` out whatever the rules say. */
@RunWith(AndroidJUnit4::class)
class PhoneFolderTests {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** A process is isolated or ordinary for good, and other classes here need it isolated: so all are, in whatever order they come. */
    @Before fun isolated() = TestIsolation.start(listOf(TestIsolation.IN_MEMORY), context.cacheDir, restored = false)

    @Test fun messagesAndTheServersClockStayOnThisPhone() {
        val places = listOf(true, false).flatMap { listOf(messagesFolder(context, it), serverClockFile(context, it)) }
        for (place in places) assertTrue("$place", place.startsWith(phoneFolder(context)))
        assertEquals("each server has its own", 4, places.distinct().size)
        // Signing out empties the folder of Messages, and the clock stays.
        for (folder in places) for (other in places) assertTrue(folder == other || !other.startsWith(folder))
    }

    /** The folders of the secrets, of what is owed and of the note about the engine's profiles are in the one that neither a backup nor a move to another phone takes along. */
    @Test fun theSecretsAreInNoBackup() {
        assertEquals(phoneFolder(context).resolve("Keys"), secretsFolder(context))
        assertEquals(phoneFolder(context).resolve("Owed"), owedFolder(context))
        assertEquals(phoneFolder(context).resolve("Engine"), engineNoteFolder(context))
        assertEquals(context.noBackupFilesDir.resolve("Plain"), phoneFolder(context, isolated = null))
    }
}
