package com.appsonar.thellmadventure.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric because of android.graphics.Paint.
@RunWith(RobolectricTestRunner::class)
class PaintKitTest {

    @Test
    fun `solid returns the same cached instance per color`() {
        val a = PaintKit.solid(0xFF123456.toInt())
        val b = PaintKit.solid(0xFF123456.toInt())
        assertSame(a, b)
        assertEquals(0xFF123456.toInt(), a.color)
        assertNotSame(a, PaintKit.solid(0xFF654321.toInt()))
    }

    @Test
    fun `line caches per color AND width`() {
        val a = PaintKit.line(0xFF123456.toInt(), 4f)
        assertSame(a, PaintKit.line(0xFF123456.toInt(), 4f))
        assertEquals(4f, a.strokeWidth)
        // Same color, different width → separate instance
        val b = PaintKit.line(0xFF123456.toInt(), 8f)
        assertNotSame(a, b)
        assertEquals(8f, b.strokeWidth)
        // Same width, different color → separate instance
        assertNotSame(a, PaintKit.line(0xFF654321.toInt(), 4f))
    }
}
