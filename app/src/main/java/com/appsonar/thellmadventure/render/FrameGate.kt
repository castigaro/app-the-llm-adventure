package com.appsonar.thellmadventure.render

import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType

/**
 * Decides how the IsoView keeps ticking after a frame – deliberately as
 * pure functions without Android dependencies, so that the logic stays testable
 * as a fast JVM test. Before this loop the view ran permanently at
 * vsync, even when nothing was moving.
 */
object FrameGate {

    enum class Mode {
        /** Full frame rate: player walking, camera following or gesture active. */
        VSYNC,

        /** Leisurely pace (~10 fps) for breathing, fire, water and fog. */
        AMBIENT,

        /** Standstill: no self-invalidation, the next frame comes from outside. */
        IDLE,
    }

    fun mode(motion: Boolean, cameraIdle: Boolean, ambientVisible: Boolean): Mode = when {
        motion || !cameraIdle -> Mode.VSYNC
        ambientVisible -> Mode.AMBIENT
        else -> Mode.IDLE
    }

    /**
     * true if the PropPainter animates this prop over time
     * (embers, flame, blinking, swinging) or shows an item sparkle –
     * only such props keep the ambient pace awake.
     */
    fun propAnimated(prop: Prop): Boolean {
        if (prop.itemId != null) return true // sparkle
        return when (prop.type) {
            PropType.OFEN, PropType.KAMIN, PropType.TERMINAL, PropType.KONSOLE ->
                prop.states["an"] == true
            PropType.LAMPE -> prop.states["an"] != false // glows by default
            // Always pulses, swings, bubbles or sways
            PropType.KRISTALL, PropType.ALTAR, PropType.UHR, PropType.KESSEL,
            PropType.BRUNNEN, PropType.PFLANZE -> true
            else -> false
        }
    }
}
