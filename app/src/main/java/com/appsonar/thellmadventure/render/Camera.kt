package com.appsonar.thellmadventure.render

import kotlin.math.min

/**
 * The camera makes rooms larger than the display possible – that did not exist
 * in Kap-Krakenzahn (there a room was always exactly screen-sized).
 *
 * [x]/[y] is the world point that lies at the viewport center. The default is
 * follow mode (smooth tracking of the player); a one-finger drag
 * switches to manual panning until [recenter] is called.
 */
class Camera {

    var x = 0f
        private set
    var y = 0f
        private set

    /** Effective zoom factor world→screen (base zoom × user pinch). */
    var zoom = 1f

    /** Base zoom = display density; the pinch factor moves relative to it. */
    var baseZoom = 0f

    var viewW = 0f
    var viewH = 0f

    /** true as long as the player has panned manually (follow paused). */
    var manualPan = false
        private set

    /** Snaps the camera to a world point (e.g. after a room change). */
    fun jumpTo(wx: Float, wy: Float) {
        x = wx
        y = wy
        manualPan = false
    }

    /** Smooth tracking toward the player; in pan mode nothing happens. */
    fun follow(targetWx: Float, targetWy: Float, dtSeconds: Float) {
        if (manualPan) return
        val t = min(1f, dtSeconds * 4f)
        x += (targetWx - x) * t
        y += (targetWy - y) * t
    }

    /** Manual panning by a screen delta (finger drag). */
    fun panBy(dxPx: Float, dyPx: Float) {
        manualPan = true
        x -= dxPx / zoom
        y -= dyPx / zoom
    }

    /** Re-enables follow mode (tap to walk or the „Zentrieren" chip). */
    fun recenter() {
        manualPan = false
    }

    /**
     * Pinch zoom around a screen focus point: the world point under the
     * fingers stays in place. Clamped to [MIN_SCALE]..[MAX_SCALE] relative
     * to the base zoom.
     */
    fun scaleBy(factor: Float, focusSx: Float, focusSy: Float) {
        if (baseZoom <= 0f) return
        val newZoom = (zoom * factor).coerceIn(baseZoom * MIN_SCALE, baseZoom * MAX_SCALE)
        if (newZoom == zoom) return
        val wx = worldXFromScreen(focusSx)
        val wy = worldYFromScreen(focusSy)
        zoom = newZoom
        x = wx - (focusSx - viewW / 2f) / zoom
        y = wy - (focusSy - viewH / 2f) / zoom
        manualPan = true
    }

    /**
     * Clamps the camera to the room bounds: rooms smaller than the viewport
     * are centered, larger ones scroll without running past the edge.
     */
    fun clampToRoom(roomW: Int, roomH: Int) {
        clampToBounds(
            IsoMath.roomMinX(roomH), IsoMath.roomMaxX(roomW),
            IsoMath.roomMinY(), IsoMath.roomMaxY(roomW, roomH),
        )
    }

    /** Clamps the camera to arbitrary world bounds (outdoor map, rooms). */
    fun clampToBounds(minWx: Float, maxWx: Float, minWy: Float, maxWy: Float) {
        if (viewW <= 0f || viewH <= 0f || zoom <= 0f) return
        val margin = IsoMath.TILE_H
        x = clampAxis(x, minWx - margin, maxWx + margin, viewW / (2f * zoom))
        y = clampAxis(y, minWy - margin, maxWy + margin, viewH / (2f * zoom))
    }

    private fun clampAxis(value: Float, min: Float, max: Float, halfView: Float): Float {
        // If the room fits completely into the viewport, it is centered.
        if (max - min <= 2f * halfView) return (min + max) / 2f
        return value.coerceIn(min + halfView, max - halfView)
    }

    /** Screen→world (for touch picking). */
    fun worldXFromScreen(sx: Float): Float = (sx - viewW / 2f) / zoom + x

    fun worldYFromScreen(sy: Float): Float = (sy - viewH / 2f) / zoom + y

    companion object {
        const val MIN_SCALE = 0.6f
        const val MAX_SCALE = 2.5f
    }
}
