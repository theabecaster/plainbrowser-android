package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.FileAsk.Wants
import com.plainbrowser.core.browsercore.FileChooser.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FileInputRulesTests {
    private val kinds = mapOf("pdf" to "application/pdf", "heic" to "image/heic", "png" to "image/png", "mp4" to "video/mp4")
    private fun chooser(vararg accept: String, wants: Wants = Wants.One, capture: Boolean = false, name: String? = null) = FileInputRules.chooser(FileAsk(wants, accept.toList(), capture, name), kinds::get)

    @Test fun picturesAndVideos() {
        assertEquals(Photos(Media.Pictures, false), chooser("image/*"))
        assertEquals(Photos(Media.Pictures, true), chooser("image/png", ".HEIC", wants = Wants.Many))
        assertEquals(Photos(Media.Videos, false), chooser(".mp4"))
        assertEquals(Photos(Media.Both, false), chooser("image/*, video/*"), "one word with a comma")
    }

    @Test fun takenNow() {
        val photos = Photos(Media.Pictures, false)
        assertEquals(Camera(isVideo = false, photos), chooser("image/*", capture = true))
        assertEquals(Camera(isVideo = true, Photos(Media.Videos, false)), chooser("video/*", capture = true))
        assertEquals(Camera(isVideo = false, Photos(Media.Both, false)), chooser("image/*", "video/*", capture = true))
        assertEquals(Documents(listOf("audio/*"), false), chooser("audio/*", capture = true), "no camera takes sound")
        assertEquals(Documents(listOf("*/*"), false), chooser(capture = true))
    }

    @Test fun everythingElseIsADocument() {
        assertEquals(Documents(listOf("*/*"), false), chooser())
        assertEquals(Documents(listOf("*/*"), false), chooser("", " , "))
        assertEquals(Documents(listOf("application/pdf"), true), chooser(".pdf", "application/pdf", wants = Wants.Many))
        assertEquals(Documents(listOf("image/*", "application/pdf"), false), chooser("image/*", ".pdf"))
        for (unknown in listOf(".xyz", "pdf", "image/", "image/*/x", "*/pdf", "*/*")) assertEquals(Documents(listOf("*/*"), false), chooser("image/*", unknown), unknown)
    }

    /** Android could not carry them to the other app. */
    @Test fun tooManyKindsAreAll() {
        fun kinds(length: Int) = arrayOf("image/png", "image/" + "x".repeat(length - 15))
        assertEquals(Photos(Media.Pictures, false), chooser(*kinds(FixedChoices.dialogTextLimit)))
        assertEquals(Documents(listOf("*/*"), false), chooser(*kinds(FixedChoices.dialogTextLimit + 1)))
    }

    @Test fun foldersAndSaving() {
        assertEquals(Folder, chooser("image/*", wants = Wants.Folder))
        assertEquals(Save("application/pdf", "a.pdf"), chooser(".pdf", wants = Wants.Save, name = "a.pdf"))
        for (loose in listOf(arrayOf(), arrayOf("image/*"), arrayOf(".pdf", ".png"))) assertEquals(Save("application/octet-stream", null), chooser(*loose, wants = Wants.Save))
    }

    private val own = setOf("com.plainbrowser.android.files", "com.plainbrowser.android.start")
    private val camera = "content://com.plainbrowser.android.files/camera/1"
    private fun allowed(vararg given: String, wants: Wants = Wants.One, camera: String? = null) = FileInputRules.allowed(given.toList(), FileAsk(wants), own, camera)

    @Test fun whatAPickerGaveGoesToThePage() {
        val a = "content://media/picker/0/a"
        val b = "content://com.other.files/b?x=1"
        assertEquals(listOf(a), allowed(a))
        assertEquals(listOf(a, b), allowed(a, b, a, wants = Wants.Many))
        assertEquals(listOf(a), allowed(a, b), "the page asked for one")
        assertEquals(emptyList<String>(), allowed())
        assertEquals(listOf(camera), allowed(camera, camera = camera))
    }

    @Test fun nothingOfPlainsOwnGoesToThePage() {
        val bad = listOf(
            "file:///data/data/com.plainbrowser.android/files/a", "/data/a", "", "https://a.example/", "content:/a", "content:///a", "CONTENT://media/a", camera,
            "content://com.plainbrowser.android.files", "content://com.plainbrowser.android.files?a", "content://com.plainbrowser.android.files#a", "content://com.plainbrowser.android.files\\a",
            "content://0@com.plainbrowser.android.files/a", "content://a@0@com.plainbrowser.android.start/a", "content://com%2Eplainbrowser.android.files/a", "content://0%40com.plainbrowser.android.files/a",
            "content://COM.plainbrowser.android.files/a", "content://%zz/a",
        )
        for (address in bad) assertEquals(emptyList<String>(), allowed(address), address)
        assertEquals(emptyList<String>(), allowed("content://media/a", bad[0], wants = Wants.Many), "one bad address spoils the rest")
        for (sign in listOf(" ", "\n", "\r", "\t", "\u007f", "%0a", "%20")) assertEquals(emptyList<String>(), allowed("content://com.plain${sign}browser.app.files/camera/1"), sign)
        assertEquals(emptyList<String>(), allowed("content://com.plainbrowser.android.files/camera/2", camera = camera), "another file of the camera's folder")
    }
}
