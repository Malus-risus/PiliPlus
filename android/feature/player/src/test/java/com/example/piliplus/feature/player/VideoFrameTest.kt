package com.example.piliplus.feature.player

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFrameTest {
    @Test fun selectsCenteredSurfaceAndAllowsLetterboxBounds() {
        val bounds = Rect(100f, 50f, 500f, 350f)
        assertEquals(0, uniqueCenteredSurfaceIndex(listOf(Rect(120f, 70f, 480f, 330f)), bounds))
        assertEquals(0, uniqueCenteredSurfaceIndex(listOf(Rect(121f, 70f, 481f, 330f)), bounds))
        assertEquals(0, uniqueCenteredSurfaceIndex(listOf(Rect(250f, 150f, 350f, 250f)), bounds))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(200f, 100f, 300f, 200f)), bounds))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(90f, 50f, 510f, 350f)), bounds))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(0f, 0f, 80f, 80f)), bounds))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(120f, 70f, 480f, 330f), Rect(130f, 80f, 470f, 320f)), bounds))
    }

    @Test fun ignoresInvalidBoundsAndRejectsOversizedFrames() {
        assertNull(uniqueCenteredSurfaceIndex(emptyList(), Rect(2f, 2f, 2f, 10f)))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(0f, 0f, 10f, 10f)), Rect(Float.NaN, 0f, 10f, 10f)))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(0f, 0f, 10f, 10f)), Rect(0f, 0f, Float.POSITIVE_INFINITY, 10f)))
        assertNull(uniqueCenteredSurfaceIndex(listOf(Rect(0f, 0f, 0f, 10f)), Rect(0f, 0f, 10f, 10f)))
        assertTrue(isSafeFrameSize(3840, 2160))
        assertTrue(isSafeFrameSize(4096, 4096))
        assertFalse(isSafeFrameSize(8192, 4096))
        assertFalse(isSafeFrameSize(0, 100))
    }
}
