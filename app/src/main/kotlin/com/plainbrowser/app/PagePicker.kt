package com.plainbrowser.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.ActivityResult
import androidx.core.net.toUri
import com.plainbrowser.app.Awaited.Answer
import com.plainbrowser.core.browsercore.FileAsk
import com.plainbrowser.core.browsercore.FileChooser
import com.plainbrowser.core.browsercore.FileInputRules
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.DownloadNames
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.PageQuestion.PickedFiles
import com.plainbrowser.platform.android.CameraFiles
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a page's file input opens: the photo picker, the camera or the document picker, all of them Android's. Main thread. */
internal class PagePicker(
    private val scope: CoroutineScope, private val camera: CameraFiles, /** In the window of the tab, once that is resumed. Null: another tab is in front there by then. */ private val open: suspend (TabID, Intent, over: suspend () -> Unit) -> Answer<ActivityResult>?, private val mayTakePictures: suspend (EngineTab) -> Boolean, private val typeOf: (String) -> String?,
) {
    /** Null: the person picked nothing, or nothing could be opened. */
    suspend fun pick(tab: EngineTab, ask: FileAsk): PickedFiles? {
        // The phone's list of kinds is a file.
        val chooser = withContext(Dispatchers.IO) { FileInputRules.chooser(ask, typeOf) }
        if (chooser !is FileChooser.Camera) return picked(tab, chooser)
        // The person tapped the page's own button for it, so only Android asks.
        return if (mayTakePictures(tab)) taken(tab, chooser) else picked(tab, chooser.otherwise)
    }

    private suspend fun picked(tab: EngineTab, chooser: FileChooser): PickedFiles? = (open(tab.id, intent(chooser)) {} as? Answer.Came)?.it?.takeIf { it.resultCode == Activity.RESULT_OK }?.let { PickedFiles(granted(it.data)) }

    private suspend fun taken(tab: EngineTab, chooser: FileChooser.Camera): PickedFiles? {
        // Known before it is there: the page may go while it is made.
        var made: File? = null
        try {
            val file = try { withContext(Dispatchers.IO) { camera.make(chooser.isVideo) { made = it } } } catch (_: IOException) { return null }
            val address = camera.address(file)
            // The camera's right ends with its answer, also while that waits behind the lock.
            val answer = open(tab.id, taking(chooser.isVideo, address)) { withContext(Dispatchers.IO) { camera.close(address) } } ?: return null
            if (answer == Answer.NoApp) return picked(tab, chooser.otherwise)
            val hasPicture = withContext(Dispatchers.IO) { file.length() > 0 }
            if ((answer as? Answer.Came)?.it?.resultCode != Activity.RESULT_OK || !hasPicture) return null
            made = null
            return PickedFiles(listOf(address.toString()), address.toString()) { delete(file) }
        } finally { made?.let(::delete) }
    }

    private fun delete(file: File) { scope.launch(Dispatchers.IO) { camera.delete(file) } }

    companion object {
        private const val RIGHTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        fun intent(chooser: FileChooser): Intent = when (chooser) {
            is FileChooser.Photos -> Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                when (chooser.media) {
                    FileChooser.Media.Pictures -> type = "image/*"
                    FileChooser.Media.Videos -> type = "video/*"
                    // Without a type it shows both.
                    FileChooser.Media.Both -> Unit
                }
                if (chooser.isMany) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
            }
            is FileChooser.Documents -> Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, chooser.isMany).apply {
                type = chooser.types.singleOrNull() ?: "*/*"
                if (chooser.types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, chooser.types.toTypedArray())
            }
            FileChooser.Folder -> Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            is FileChooser.Save -> Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(chooser.type).putExtra(Intent.EXTRA_TITLE, chooser.name?.let(DownloadNames::safe))
            is FileChooser.Camera -> error("it needs a file of its own")
        }

        private fun taking(isVideo: Boolean, address: Uri) = Intent(if (isVideo) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, address).addFlags(RIGHTS)
            .apply { clipData = ClipData.newRawUri(null, address) }

        /** Only with a grant to read in this very answer: without one the other app may name what Plain alone can read. */
        fun granted(answer: Intent?): List<String> {
            if (answer == null || answer.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return emptyList()
            val several = answer.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
            return (several + listOfNotNull(answer.data)).map(Uri::toString).distinct()
        }

        /** The files of an answer that came too late: Plain gives its own rights to them back. */
        fun letGo(context: Context, answer: Intent?) = granted(answer).forEach { context.revokeUriPermission(context.packageName, it.toUri(), RIGHTS) }
    }
}
