package com.leonpin.core.model

import com.leonpin.core.layout.WallLayoutEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CanvasDocumentTest {

    @Test
    fun `default document is static and allows adding dynamic media`() {
        val doc = CanvasDocument()
        assertEquals(0, doc.dynamicMediaCount())
        assertFalse(doc.hasAnyAnimation())
        assertTrue(doc.canAddDynamicMedia())
        assertEquals(1, doc.maxDynamicFrameCount())
    }

    @Test
    fun `dynamicMediaCount enforces MAX_DYNAMIC_LAYERS across slots, stickers, and photo cards`() {
        val doc = CanvasDocument(
            slotMedia = mapOf(
                "slot_0" to SlotMedia(assetId = "a0", isDynamic = true, frameCount = 24),
                "slot_1" to SlotMedia(assetId = "a1", isDynamic = false, frameCount = 1),
                "slot_2" to SlotMedia(assetId = "a2", isDynamic = true, frameCount = 12),
            ),
            layers = listOf(
                CutoutStickerLayer(id = "s1", assetId = "c1", isDynamic = true, frameCount = 30),
                PhotoCardLayer(id = "p1", assetId = "p1", isDynamic = true, frameCount = 18),
                TextLayer(id = "t1", text = "Hello", motionEffect = TextMotionEffect.BREATHE),
            ),
        )

        assertEquals(4, MAX_DYNAMIC_LAYERS)
        assertEquals(MAX_DYNAMIC_LAYERS, WallLayoutEngine.MAX_WALL_LIVE_ITEMS)
        assertEquals(MAX_DYNAMIC_LAYERS, doc.dynamicMediaCount())
        assertFalse(doc.canAddDynamicMedia())
        assertTrue(doc.hasAnyAnimation())
        // TextLayer is dynamic -> 3000ms * 12fps / 1000 = 36 frames > 30
        assertEquals(36, doc.maxDynamicFrameCount())
    }

    @Test
    fun `animated text alone triggers hasAnyAnimation without consuming dynamic media slots`() {
        val doc = CanvasDocument(
            layers = listOf(
                TextLayer(id = "t1", text = "LeonPin", motionEffect = TextMotionEffect.ORBIT),
            ),
        )
        assertEquals(0, doc.dynamicMediaCount())
        assertTrue(doc.canAddDynamicMedia())
        assertTrue(doc.hasAnyAnimation())
        assertEquals(36, doc.maxDynamicFrameCount())
    }

    @Test
    fun `UndoStack pushes, deduplicates, caps maxSize, undoes, and resets cleanly`() {
        val stack = UndoStack(initial = "s0", maxSize = 3)
        assertEquals("s0", stack.current)
        assertFalse(stack.canUndo)
        assertEquals("s0", stack.undo())

        stack.push("s0") // duplicate ignored
        assertFalse(stack.canUndo)

        stack.push("s1")
        stack.push("s2")
        stack.push("s3") // s0 evicted due to maxSize=3
        assertEquals("s3", stack.current)
        assertTrue(stack.canUndo)

        assertEquals("s2", stack.undo())
        assertEquals("s1", stack.undo())
        assertFalse(stack.canUndo)
        assertEquals("s1", stack.undo())

        stack.push("s9")
        stack.reset("fresh")
        assertEquals("fresh", stack.current)
        assertFalse(stack.canUndo)
    }

    @Test
    fun `UndoStack allStates and redo track history consistently`() {
        val stack = UndoStack(initial = "s0", maxSize = 4)
        assertEquals(listOf("s0"), stack.allStates())
        assertFalse(stack.canRedo)

        stack.push("s1")
        stack.push("s2")
        assertEquals(listOf("s0", "s1", "s2"), stack.allStates())

        assertEquals("s1", stack.undo())
        assertTrue(stack.canRedo)
        assertEquals(setOf("s0", "s1", "s2"), stack.allStates().toSet())

        assertEquals("s2", stack.redo())
        assertFalse(stack.canRedo)
        assertEquals(listOf("s0", "s1", "s2"), stack.allStates())

        // Pushing a new branch after undo clears redo history
        assertEquals("s1", stack.undo())
        stack.push("s3")
        assertFalse(stack.canRedo)
        assertEquals(listOf("s0", "s1", "s3"), stack.allStates())
    }
}
