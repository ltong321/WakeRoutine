package com.wakeroutine.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTapTest {
    private val portrait = ScreenSignature(width = 1080, height = 2400, rotation = 0)

    @Test
    fun tapPointMustBeInsideTheScreen() {
        assertTrue(TapPoint(0, 0, portrait).isValid())
        assertTrue(TapPoint(1079, 2399, portrait).isValid())
        assertFalse(TapPoint(1080, 100, portrait).isValid())
        assertFalse(TapPoint(100, 2400, portrait).isValid())
        assertFalse(TapPoint(-1, 100, portrait).isValid())
    }

    @Test
    fun tapPointRequiresTheSameScreenSizeAndRotation() {
        val saved = TapPoint(1050, 182, portrait)

        assertTrue(saved.matches(ScreenSignature(1080, 2400, 0)))
        assertFalse(saved.matches(ScreenSignature(1080, 2400, 1)))
        assertFalse(saved.matches(ScreenSignature(1200, 2400, 0)))
    }

    @Test
    fun rawReticleCoordinateIsRoundedAndClamped() {
        assertEquals(TapPoint(1050, 182, portrait), calibratedTapPoint(1049.6f, 182.2f, portrait))
        assertEquals(TapPoint(1079, 2399, portrait), calibratedTapPoint(1080f, 2400f, portrait))
        assertEquals(TapPoint(0, 0, portrait), calibratedTapPoint(-10f, -0.2f, portrait))
    }

    @Test
    fun emptyScreenMeasurementStillProducesInvalidPoint() {
        val empty = ScreenSignature(0, 0, 0)
        assertFalse(calibratedTapPoint(20f, 30f, empty).isValid())
    }
}
