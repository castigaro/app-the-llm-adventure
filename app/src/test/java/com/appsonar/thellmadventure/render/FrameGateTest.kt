package com.appsonar.thellmadventure.render

import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameGateTest {

    @Test
    fun `a still image without animation stops the loop`() {
        assertEquals(
            FrameGate.Mode.IDLE,
            FrameGate.mode(motion = false, cameraIdle = true, ambientVisible = false),
        )
    }

    @Test
    fun `motion or a moving camera force the full frame rate`() {
        assertEquals(
            FrameGate.Mode.VSYNC,
            FrameGate.mode(motion = true, cameraIdle = true, ambientVisible = false),
        )
        assertEquals(
            FrameGate.Mode.VSYNC,
            FrameGate.mode(motion = false, cameraIdle = false, ambientVisible = true),
        )
    }

    @Test
    fun `visible shimmer forces the ambient rate`() {
        assertEquals(
            FrameGate.Mode.AMBIENT,
            FrameGate.mode(motion = false, cameraIdle = true, ambientVisible = true),
        )
    }

    @Test
    fun `animated props are recognized by type and state`() {
        // A stove animates only when it is on
        val stove = Prop("p1", PropType.OFEN, 1, 1, "Ofen")
        assertFalse(FrameGate.propAnimated(stove))
        stove.states["an"] = true
        assertTrue(FrameGate.propAnimated(stove))

        // Lamps glow by default unless explicitly off
        val lamp = Prop("p2", PropType.LAMPE, 1, 2, "Lampe")
        assertTrue(FrameGate.propAnimated(lamp))
        lamp.states["an"] = false
        assertFalse(FrameGate.propAnimated(lamp))

        // Crystals always pulse, crates never
        assertTrue(FrameGate.propAnimated(Prop("p3", PropType.KRISTALL, 1, 3, "Kristall")))
        assertFalse(FrameGate.propAnimated(Prop("p4", PropType.KISTE, 1, 4, "Kiste")))
    }

    @Test
    fun `item sparkle makes any prop animated`() {
        val crate = Prop("p1", PropType.KISTE, 1, 1, "Kiste", itemId = "i1")
        assertTrue(FrameGate.propAnimated(crate))
    }
}
