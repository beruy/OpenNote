package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream

class ConnectorsTest {
    private fun box(x: Float, y: Float, kind: ShapeKind = ShapeKind.RECTANGLE): Ink {
        val shape=ShapeSpec(kind,listOf(InkPoint(x,y),InkPoint(x+.16f,y+.12f)))
        return Ink(shape.outline(3f),0xFF444444.toInt(),3f,InkTool.SHAPE,shape)
    }
    private fun connected(route: ConnectorRoute = ConnectorRoute.STRAIGHT) =
        NoteDocument(strokes=listOf(box(.1f,.15f),box(.65f,.6f,ShapeKind.ELLIPSE)))
            .connect(0,1,1,3,InkPoint(.65f,.66f),route)

    @Test fun attachedArrowMovesResizesAndRotatesWithItsTargetsInOneUndoStep() {
        val original=connected()
        val moved=original.transform(setOf(0),.08f,.05f,1.2f)
        val line=moved.strokes.last().shape!!
        assertEquals(moved.strokes[0].connectorAnchors(moved.pageSize)[1],line.controls[0])
        assertEquals(original.strokes.last().shape!!.controls[1],line.controls[1])
        assertEquals(original.strokes,moved.undoLast().strokes)
        assertEquals(moved.strokes,moved.undoLast().redoLast().strokes)
        val turned=moved.rotateObjects(setOf(1),90f)
        assertEquals(turned.strokes[1].connectorAnchors(turned.pageSize)[3],turned.strokes.last().shape!!.controls[1])
        assertEquals(moved.strokes,turned.undoLast().strokes)
    }
    @Test fun layerOrderAndDeletionKeepTheCorrectTargetAndUndoRestoresTheAttachment() {
        val original=connected()
        val arranged=original.arrange(setOf(0),true)
        val source=arranged.strokes.last()
        val line=arranged.strokes.first { it.shape?.connector != null }
        assertEquals(source.objectId,line.shape!!.connector!!.start!!.objectId)
        val removed=original.erase(setOf(0))
        assertNull(removed.strokes.last().shape!!.connector!!.start)
        assertNotNull(removed.strokes.last().shape!!.connector!!.end)
        assertEquals(original.strokes.last().shape!!.controls[0],removed.strokes.last().shape!!.controls[0])
        assertEquals(original.strokes,removed.undoLast().strokes)
    }
    @Test fun draggingAnEndpointDetachesOnlyThatEndpoint() {
        val original=connected()
        val ink=original.strokes.last()
        val spec=ink.shape!!.copy(controls=listOf(InkPoint(.4f,.3f),ink.shape.controls[1]))
        val changed=original.replace(mapOf(2 to ink.copy(shape=spec,points=spec.outline(ink.width))))
        assertNull(changed.strokes.last().shape!!.connector!!.start)
        assertNotNull(changed.strokes.last().shape!!.connector!!.end)
        assertEquals(InkPoint(.4f,.3f),changed.strokes.last().shape!!.controls[0])
    }
    @Test fun duplicationRemapsInternalAttachmentsAndDetachesExternalOnes() {
        val original=connected()
        val copy=original.strokes.withFreshGroups()
        assertNotEquals(original.strokes[0].objectId,copy[0].objectId)
        assertEquals(copy[0].objectId,copy.last().shape!!.connector!!.start!!.objectId)
        assertEquals(copy[1].objectId,copy.last().shape!!.connector!!.end!!.objectId)
        val pasted=original.addAll(copy)
        val moved=pasted.transform(setOf(3,4,5),-.03f,-.03f,1f)
        assertEquals(original.strokes,moved.strokes.take(3))
        assertEquals(moved.strokes[3].connectorAnchors(moved.pageSize)[1],moved.strokes[5].shape!!.controls[0])
        val lone=listOf(original.strokes.last()).withFreshGroups().single().shape!!.connector!!
        assertNull(lone.start);assertNull(lone.end)
    }
    @Test fun endpointHandleSnapsToANewTargetAndUndoRestoresBothIdentities() {
        val original=connected().add(box(.35f,.35f))
        val ink=original.strokes[2]
        val point=original.strokes[3].connectorAnchors(original.pageSize)[0]
        val spec=ink.shape!!.copy(controls=listOf(ink.shape.controls[0],point))
        val attached=original.replaceConnectorShape(2,ink.copy(shape=spec,points=spec.outline(ink.width)))
        assertNotNull(attached.strokes[3].objectId)
        assertEquals(attached.strokes[3].objectId,attached.strokes[2].shape!!.connector!!.end!!.objectId)
        assertEquals(point,attached.strokes[2].shape!!.controls[1])
        assertEquals(original.strokes,attached.undoLast().strokes)
    }
    @Test fun everyRouteAndItsUndoHistorySurviveSavingWhileOrdinaryPagesUseTheirOldVersion() {
        ConnectorRoute.entries.forEach { route ->
            val original=connected(route).transform(setOf(1),0f,-.04f,1f)
            val bytes=ByteArrayOutputStream().also { NoteCodec.write(original,it) }.toByteArray()
            val saved=NoteCodec.read(ByteArrayInputStream(bytes))
            assertEquals(original,saved)
            assertEquals(original.undoLast().strokes,saved.undoLast().strokes)
            assertEquals(route,saved.strokes.last().shape!!.connector!!.route)
            DataInputStream(ByteArrayInputStream(bytes)).use { it.readInt();assertEquals(26,it.readInt()) }
        }
        val bytes=ByteArrayOutputStream().also { NoteCodec.write(NoteDocument(strokes=listOf(box(.1f,.1f))),it) }.toByteArray()
        DataInputStream(ByteArrayInputStream(bytes)).use { it.readInt();assertEquals(19,it.readInt()) }
    }
    @Test fun elbowSegmentsAreOrthogonalAndArrowUsesLastSegmentForItsHead() {
        val note=connected(ConnectorRoute.ELBOW)
        val ink=note.strokes.last();val spec=ink.shape!!
        val base=ink.points.dropLast(lineHeadPointCount(LineHead.ARROW))
        assertEquals(spec.controls.first(),base.first());assertEquals(spec.controls.last(),base.last())
        assertTrue(base.zipWithNext().all { (a,b) -> a.x==b.x || a.y==b.y })
        assertEquals(base[0].y,base[1].y,0.00001f)
        assertEquals(base[base.lastIndex-1].y,base.last().y,0.00001f)
        assertTrue(connected(ConnectorRoute.CURVED).strokes.last().points.size > ink.points.size)
    }
    @Test fun invalidOrLockedTargetsDoNotCreateAnArrow() {
        val original=connected()
        assertEquals(original,original.connect(0,1,0,3,InkPoint(.2f,.3f)))
        assertEquals(original,original.connect(0,4,1,3,InkPoint(.2f,.3f)))
        val locked=original.replace(mapOf(0 to original.strokes[0].copy(locked=true)))
        assertEquals(locked,locked.connect(0,1,1,3,InkPoint(.2f,.3f)))
    }
}
