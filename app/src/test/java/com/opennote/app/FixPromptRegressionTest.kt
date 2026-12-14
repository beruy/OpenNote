package com.opennote.app

import androidx.compose.ui.geometry.Offset
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class FixPromptRegressionTest {
    private fun ink(name: String) = Ink(listOf(InkPoint(.2f,.2f),InkPoint(.6f,.6f)),123,3f,text=name)
    private fun page(name: String) = NoteDocument(strokes=listOf(ink(name)))

    @Test fun insertingBeforeTheOpenPageKeepsThatPageOpenWhileOtherLocalInkMerges() {
        val baseBook=NamedNotebook("book","Book",Notebook(listOf(page("A"),page("B"),page("C")),2),modified=1)
        val base=NotebookLibrary(listOf(baseBook),baseBook.id)
        val local=base.copy(books=listOf(baseBook.copy(modified=2,notebook=baseBook.notebook.copy(
            pages=listOf(page("A").add(ink("Local")),page("B"),page("C"))))))
        val remote=base.copy(books=listOf(baseBook.copy(modified=3,notebook=Notebook(listOf(page("A"),page("B"),page("Inserted"),page("C"))))))
        val merged=reconcileCloudLibrary(local,remote,base)
        assertEquals(1,merged.books.size)
        assertEquals(3,merged.selected!!.notebook.current)
        assertEquals("C",merged.selected!!.notebook.page.strokes.single().text)
        assertEquals(listOf("A","Local"),merged.selected!!.notebook.pages.first().strokes.map { it.text })
    }

    @Test fun unknownPenStyleRendersAsNaturalAndRoundTripsWithoutLosingItsOrdinal() {
        val original=NoteDocument(strokes=listOf(ink("Future brush").copy(rawPenStyle=250)))
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(original,it) }.toByteArray()
        val decoded=NoteCodec.read(bytes.inputStream())
        assertEquals(PenStyle.NATURAL,decoded.strokes.single().penStyle)
        assertEquals(250,decoded.strokes.single().rawPenStyle)
        assertArrayEquals(bytes,ByteArrayOutputStream().also { NoteCodec.write(decoded,it) }.toByteArray())
        val book=NamedNotebook("book","Book",Notebook(listOf(original)))
        assertTrue(book.sameCloudContent(book.copy(notebook=Notebook(listOf(decoded)))))
        assertNotEquals(decoded.strokes.single(),decoded.strokes.single().copy(rawPenStyle=null))
    }

    @Test fun permanentCloudFailuresStopRetryButNetworkAndRevisionFailuresRemainRetryable() {
        assertNotNull(permanentCloudFailure(CloudLibraryFormatException(IllegalArgumentException("Unsupported note version"))))
        assertNotNull(permanentCloudFailure(CloudLibraryFormatException(java.io.UTFDataFormatException("Invalid stored text"))))
        assertNull(permanentCloudFailure(IllegalArgumentException("Local validation failed")))
        assertNull(permanentCloudFailure(java.io.UTFDataFormatException("Invalid local text")))
        assertTrue(permanentCloudFailure(IllegalArgumentException("Sync would exceed the notebook limit"))!!.contains("notebook limit"))
        assertTrue(permanentCloudFailure(IOException("Keep space for a sync conflict notebook, then retry"))!!.contains("conflict notebook"))
        assertNull(permanentCloudFailure(IOException("Connection reset")))
        assertNull(permanentCloudFailure(CloudVersionChanged()))
    }

    @Test fun pausedRibbonSamplesKeepThePreviousTangent() {
        val points=listOf(Offset(0f,0f),Offset(0f,10f)) + List(7) { Offset(0f,20f) }
        val tangents=ribbonTangents(points)
        assertEquals(Offset(0f,1f),tangents.last())
        assertTrue(tangents.all { it.x.isFinite() && it.y.isFinite() })
    }

    @Test fun denseFountainTurnGetsJoinsButAGentleCurveDoesNot() {
        fun curve(stepDegrees: Double): List<Offset> {
            var point = Offset.Zero
            return listOf(point) + (0..8).map { sample ->
                val angle = Math.toRadians(sample * stepDegrees)
                point += Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
                point
            }
        }
        val turn = curve(20.0)
        val widths = List(turn.size) { 20f }
        assertTrue(ribbonJoinIndices(turn, widths).any { it in 4..6 })
        assertTrue(ribbonJoinIndices(curve(3.0), widths).isEmpty())
        assertTrue(ribbonJoinIndices(listOf(Offset.Zero, Offset.Zero, Offset.Zero), listOf(20f,20f,20f)).isEmpty())
        // Subdivision and screen scaling must not change whether the apex needs a join.
        val dense = turn.zipWithNext().flatMap { (a,b) -> List(4) { a + (b-a) * (it/4f) } } + turn.last()
        assertTrue(ribbonJoinIndices(dense, List(dense.size) { 20f }).isNotEmpty())
        assertEquals(ribbonJoinIndices(turn, widths), ribbonJoinIndices(turn.map { it * 2f }, widths.map { it * 2f }))
    }

    @Test fun longDecorativeStrokeCoversItsEndWithoutExceedingTheMarkCap() {
        val points=List(30) { InkPoint(if(it%2==0) .01f else .99f, .1f+it*.02f, .7f) }
        val marks=brushMarks(points,PageSize(1000f,1000f),.5f)
        assertEquals(10000,marks.size)
        assertEquals(points.first(),marks.first().point)
        assertEquals(points.last(),marks.last().point)
    }

    @Test fun orientationUsesAnArcWindowInsteadOfAlternatingTremorSegments() {
        val points=List(101) { InkPoint(it/100f, .5f+if(it%2==0) .005f else -.005f) }
        val marks=brushMarks(points,PageSize(1000f,1000f),30f)
        assertTrue(marks.drop(1).dropLast(1).all { kotlin.math.abs(it.angle) < 25f })
    }

    @Test fun decorativeClassificationRequiresAnExplicitChoiceForEachStyle() {
        assertFalse(PenStyle.NATURAL.isDecorative); assertFalse(PenStyle.BRUSH.isDecorative)
        assertFalse(PenStyle.PENCIL.isDecorative)
        assertEquals(9,PenStyle.entries.count { it.isDecorative })
    }

    @Test fun favoritesHaveIndependentEightItemLimitsAndKeepTheOldEncoding() {
        val pens=List(10) { PenPreset(it,3f,PenStyle.NATURAL) }
        val brushes=List(10) { PenPreset(it,8f,PenStyle.OIL) }
        val bounded=boundedPenPresets(pens+brushes)
        assertEquals(pens.take(8)+brushes.take(8),bounded)
        assertEquals(bounded,bounded.map { decodePenPreset(encodePenPreset(it)) })
        assertEquals(pens.take(3),boundedPenPresets(pens.take(3)))
    }

    @Test fun codecAndWifiAgreeOnTheMaximumStoredMediaSize() {
        val encoded=java.util.Base64.getEncoder().encodeToString(ByteArray(3*1024*1024))
        assertEquals(LOCAL_MEDIA_MAX,encoded.length)
        val note=NoteDocument(strokes=listOf(ink("Image").copy(tool=InkTool.IMAGE,image=encoded)),undo=emptyList())
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        assertEquals(encoded,NoteCodec.read(bytes.inputStream()).strokes.single().image)
        val oversized=note.copy(strokes=listOf(note.strokes.single().copy(image=encoded+"A")))
        assertFalse(note.canEmbedMedia(encoded+"A"))
        assertThrows(IllegalArgumentException::class.java) { NoteCodec.write(oversized,ByteArrayOutputStream()) }
    }

    @Test fun frameDirectionRejectsReflectionAndAcceptsThePeerReply() {
        val credentials=LocalSyncCredentials("direction-test",ByteArray(32) { 7 })
        val a=LocalSyncCipher(credentials,"a","b"); val b=LocalSyncCipher(credentials,"b","a")
        val message="Private stroke".toByteArray()
        val sent=a.encrypt(message)
        assertArrayEquals(message,b.decrypt(sent))
        assertThrows(Exception::class.java) { a.decrypt(sent) }
        assertArrayEquals(message,a.decrypt(b.encrypt(message)))
    }

    @Test fun arcKindsKeepTheirSweepAndUnrelatedKindsResetIt() {
        assertEquals(.73f,shapeDetailAfterKindChange(ShapeKind.ARC,ShapeKind.OPEN_ARC,.73f),0f)
        assertEquals(.73f,shapeDetailAfterKindChange(ShapeKind.OPEN_ARC,ShapeKind.ARC,.73f),0f)
        assertEquals(.25f,shapeDetailAfterKindChange(ShapeKind.RECTANGLE,ShapeKind.ARC,.73f),0f)
        assertEquals(.5f,shapeDetailAfterKindChange(ShapeKind.ARC,ShapeKind.ELLIPSE,.73f),0f)
    }

    @Test fun shapeHexInputFiltersUppercasesAndBoundsTheValue() {
        assertEquals("A1B2C3",shapeHexInput("#a1-b2!c3"))
        assertEquals("12",shapeHexInput("gZ12?"))
        assertEquals("ABCDEF",shapeHexInput("abcdef1234"))
    }
}
