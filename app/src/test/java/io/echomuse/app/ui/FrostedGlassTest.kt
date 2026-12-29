package io.echomuse.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FrostedGlassTest {
    @Test
    fun computeGlassBoxMapsRightHalfCardCorrectly() {
        val box = FrostedGlassController.computeGlassBox(
            relX = 480f,
            relY = 48f,
            cardW = 440f,
            cardH = 384f,
            sceneW = 960,
            sceneH = 480,
            snapW = 96,
            snapH = 48,
        )
        assertNotNull(box)
        assertEquals(48, box!!.left)
        assertEquals(4, box.top)
        assertEquals(44, box.width)
        assertEquals(39, box.height)
    }

    @Test
    fun computeGlassBoxClampsOutOfBoundsAndRejectsEmpty() {
        val clamped = FrostedGlassController.computeGlassBox(
            relX = -20f,
            relY = 0f,
            cardW = 1000f,
            cardH = 500f,
            sceneW = 960,
            sceneH = 480,
            snapW = 96,
            snapH = 48,
        )
        assertNotNull(clamped)
        assertEquals(0, clamped!!.left)
        assertEquals(96, clamped.width)
        assertEquals(48, clamped.height)

        assertNull(FrostedGlassController.computeGlassBox(0f, 0f, 0f, 100f, 960, 480, 96, 48))
    }
}
