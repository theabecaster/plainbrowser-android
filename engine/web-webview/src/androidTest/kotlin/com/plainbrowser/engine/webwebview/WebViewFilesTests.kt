package com.plainbrowser.engine.webwebview

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore.Downloads
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.PageQuestion
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** File inputs (docs/plan/02, "File inputs") from a real WebView and back into it, with content access off for pages. Which chooser opens and which address is refused: `FileInputRulesTests`. */
class WebViewFilesTests {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val resolver = phone.targetContext.contentResolver
    private val folder = "plain-test-${UUID.randomUUID()}"
    private val made = mutableListOf<Uri>()

    /** A file of another provider, as a chooser would name it. */
    private fun file(name: String, type: String) = resolver.insert(Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(Downloads.DISPLAY_NAME, name)
        put(Downloads.MIME_TYPE, type)
        put(Downloads.RELATIVE_PATH, "Download/$folder")
    })!!.also {
        made += it
        resolver.openOutputStream(it)!!.use { out -> out.write("in $name".toByteArray()) }
    }.toString()

    @After fun delete() {
        for (uri in made) resolver.delete(uri, null, null)
    }

    /** Its input fills the window, so that a finger in the middle meets it. */
    private fun input(attributes: String) = """<title>input</title><meta name=viewport content='width=device-width'><style>input{position:fixed;inset:0;width:100vw;height:100vh}</style><input type=file $attributes>
        <script>const n = document.querySelector('input'); n.oncancel = () => { document.title = 'none' };
        n.onchange = async () => { document.title = JSON.stringify(await Promise.all([...n.files].map(async f => f.name + ': ' + f.type + ': ' + await f.text().catch(e => e.name)))) }</script>"""

    private fun picks(attributes: String, answer: PageQuestion.PickedFiles?, then: suspend Stage.(Told) -> Unit) = TestSite { input(attributes) }.use { site ->
        onStage {
            val told = Told().apply { this.answer = { answer } }
            val page = page(told)
            page.load("http://localhost:${site.port}/")
            until("the page is there") { told.now.run { title == "input" && !isLoading } }
            page.touch()
            until("it asks") { told.asked.isNotEmpty() }
            then(told)
            end(page)
        }
    }

    private suspend fun Told.says(title: String) = until("$title, and not ${now.title}") { now.title == title }

    @Test fun thePageReadsWhatWasPicked() = picks("accept='.pdf,image/heic,.odd' multiple", PageQuestion.PickedFiles(listOf(file("a.pdf", "application/pdf"), file("b.heic", "image/heic"), file("c.odd", "application/octet-stream")))) {
        it.says("""["a.pdf: application/pdf: in a.pdf","b.heic: image/heic: in b.heic","c.odd: : in c.odd"]""")
        assertEquals(1, it.asked.size)
    }

    @Test fun whatItAsksForArrives() {
        for ((attributes, said) in listOf(
            "" to "wants One, []",
            "accept='image/*' capture=environment" to "wants One, [image/*] now",
            "accept='.pdf,video/mp4' multiple" to "wants Many, [video/mp4, .pdf]",
        )) picks(attributes, null) {
            assertEquals(attributes, listOf(said), it.asked)
            it.says("none")
        }
    }

    /** Whatever an app gives back: of Plain's own nothing goes to a page, and no file by its path. */
    @Test fun whatIsPlainsOwnGoesToNoPage() {
        val own = phone.targetContext.ownProviders.first()
        for (address in listOf("content://$own/x", "file:///data/data/${phone.targetContext.packageName}/x", "file:///sdcard/Download/x")) {
            picks("", PageQuestion.PickedFiles(listOf(address))) { it.says("none") }
        }
    }

    /** WebView has no word for `webkitdirectory`: the page gets the files that were picked, without their folder. Its own word for a folder belongs to `showDirectoryPicker`. */
    @Test fun aFolderIsManyFiles() = picks("webkitdirectory", PageQuestion.PickedFiles(listOf(file("a.pdf", "application/pdf"), file("b.pdf", "application/pdf")))) {
        assertEquals(listOf("wants Many, []"), it.asked)
        it.says("""["a.pdf: application/pdf: in a.pdf","b.pdf: application/pdf: in b.pdf"]""")
    }
}
