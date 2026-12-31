package com.plainbrowser.core.messagescore

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `BodyFixtureTests.swift`: the bodies that the server, the iPhone and Android share (`contract/messages-fixtures/body-*.json`). */
class BodyFixtureTests {
    private val bodies = phoneBodies
    private val folder = File(System.getenv("CONTRACT_FILES") ?: "../../contract", "messages-fixtures")
    private fun body(name: String): Body = bodies.read(File(folder, name).readBytes())

    @Test fun mediaAndFileBodies() {
        val media = body("body-media.json") as Body.Media
        val items = media.items
        expect(items.size == 2 && media.text == "the trip")
        expect(items[0].type == AttachmentRef.MediaType.Jpeg && items[0].w == 2048uL && items[0].thumb != null)
        expect(items[1].type == AttachmentRef.MediaType.Mp4 && items[1].durationMs == 12_500uL)
        val (file, caption) = body("body-file.json") as Body.File
        expect(file.name == "Q3 report.pdf" && file.type == "application/pdf" && file.size == 150_160uL && caption == "numbers")
        expect(BodyKind.File.isMessage && EnvelopeMatrix.allows(BodyKind.File, EnvelopeClass.Message, Notify.Normal))
        expect(!EnvelopeMatrix.allows(BodyKind.File, EnvelopeClass.Control, Notify.None))
    }

    @Test fun groupReadReceiptBody() {
        val read = body("body-receipt-group.json") as Body.Receipt
        expect(read.state == Body.ReceiptState.Read && read.targets.size == 2 && read.seq == 41uL)
        val target = """"targets":["01a23e59-d788-77ed-85e7-19a7d552df44"]"""
        assertNull((need(bodies.orNull("""{"t":"receipt","state":"read",$target}""")) as Body.Receipt).seq)
        assertNull(bodies.orNull("""{"t":"receipt","state":"read","seq":0,$target}"""))
        assertNull(bodies.orNull("""{"t":"receipt","state":"delivered","seq":4,$target}"""))
        assertNull(bodies.orNull("""{"t":"receipt","state":"read","seq":-4,$target}"""))
        expect(EnvelopeMatrix.allows(BodyKind.Receipt, EnvelopeClass.Control, Notify.None))
    }

    @Test fun aKindOfItsOwnWouldReachOlderBuildsAsAnUnknownControl() {
        same(Body.Unknown("seen"), bodies.orNull("""{"t":"seen","seq":7}"""), "seen")
        expect(EnvelopeMatrix.allows(null, EnvelopeClass.Control, Notify.None))
    }

    @Test fun groupNameAndPhotoBodies() {
        val name = body("body-group-name.json") as Body.GroupMeta
        same(Body.GroupChange.Name("Climbing Saturdays", null), name.change, "a name")
        val photo = body("body-group-photo.json") as Body.GroupMeta
        val change = photo.change as Body.GroupChange.Photo
        expect(change.ref.type == AttachmentRef.MediaType.Jpeg && change.ref.w == 320uL && change.ref.h == 320uL && change.ref.size == 32_784uL && change.of == null)
        same(Body.GroupMeta(name.commit, Body.GroupChange.NoPhoto(null)), body("body-group-photo-removed.json"), "a removal")
        val again = body("body-group-photo-again.json") as Body.GroupMeta
        expect((again.change as Body.GroupChange.Photo).let { it.hash == change.hash && it.of == 41uL })
        same(Body.GroupMeta(name.commit, Body.GroupChange.Name("Climbing Saturdays", 17u)), body("body-group-name-again.json"), "a name said again")
        same(Body.GroupMeta(name.commit, Body.GroupChange.WantPhoto), body("body-group-photo-wanted.json"), "a request")
        expect(photo.commit == name.commit && again.commit == name.commit)
        expect(EnvelopeMatrix.allows(BodyKind.GroupMeta, EnvelopeClass.Control, Notify.None))
        expect(!EnvelopeMatrix.allows(BodyKind.GroupMeta, EnvelopeClass.Message, Notify.Normal))
    }

    @Test fun `every body that is shared is read here and comes out the same`() {
        val files = need(folder.listFiles { file -> file.name.startsWith("body-") }).sortedBy { it.name }
        assertEquals(
            listOf(
                "body-card-mention.json", "body-file.json", "body-group-name-again.json", "body-group-name.json", "body-group-photo-again.json",
                "body-group-photo-removed.json", "body-group-photo-wanted.json", "body-group-photo.json", "body-media.json", "body-receipt-group.json",
            ),
            files.map { it.name },
        )
        for (file in files) {
            val written = when (val body = bodies.read(file.readBytes())) {
                is Body.Card -> BodyEncoder.card(body.card, body.text)
                is Body.File -> BodyEncoder.file(body.file, body.text)
                is Body.Media -> BodyEncoder.media(body.items, body.text)
                is Body.GroupMeta -> BodyEncoder.groupMeta(body.commit, body.change)
                is Body.Receipt -> BodyEncoder.receipt(body.state, body.targets, body.seq)
                else -> error("$body in ${file.name}")
            }
            assertArrayEquals(StrictJSON.parse(file.readBytes()).sorted().serialized(), written, file.name)
        }
    }
}
