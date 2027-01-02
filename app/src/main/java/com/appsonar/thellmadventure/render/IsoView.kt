package com.appsonar.thellmadventure.render

import android.content.Context
import android.graphics.Canvas
import android.graphics.Picture
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.appsonar.thellmadventure.game.Pathfinder
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Look
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The isometric playing field. Like Kap-Krakenzahn's SceneView a pure
 * View/Canvas solution – but with tile pathfinding and a camera, so that
 * rooms can be larger than the display: tap = walk/interact,
 * drag = pan the view.
 *
 * Two scenes share the same mechanics: a [Room] (interior, local
 * tiles from 0,0) or the [OutdoorMap] (outdoor map, GLOBAL tiles, also
 * negative). Thanks to the linear iso math, pathfinding,
 * hit tests and paint order need no special cases at all – only walkability
 * and bounds come from the respective scene.
 *
 * Performance: the static terrain (floor, walls or parcel terrain) is
 * recorded into a [Picture] once per location and only played back
 * afterwards; the animation loop ticks in stages ([FrameGate]) – full
 * frame rate only while moving, a leisurely pace for breathing, fire and fog,
 * complete standstill with [simple] graphics and no visible animation.
 */
class IsoView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        /** The player has reached a prop. */
        fun onPropReached(prop: Prop)

        /** The player stands on a door tile (interior). */
        fun onDoorReached(door: Door)

        /** The player has reached a character. */
        fun onNpcReached(npc: Npc) {}

        /** The player stands in front of a building's entrance door (outdoor map). */
        fun onBuildingReached(building: Building) {}

        /** The player stands at a fog edge – parcel (gx,gy) is missing beyond it. */
        fun onFrontierReached(gx: Int, gy: Int) {}

        /** Empty tile tapped (walking only). */
        fun onWalkOnly() {}

        /** The target is unreachable (no path). */
        fun onBlockedTarget() {}

        /** The player character puts a foot down on this tile (for the footstep sound). */
        fun onFootstep(tx: Int, ty: Int) {}

        /** Camera pan mode entered/left (for the „Zentrieren" chip). */
        fun onPanModeChanged(panning: Boolean) {}
    }

    /** Where the current walk leads – resolved on arrival. */
    private sealed interface Goal {
        class ToProp(val prop: Prop) : Goal
        class ToDoor(val door: Door) : Goal
        class ToNpc(val npc: Npc) : Goal
        class ToBuilding(val building: Building) : Goal
        class ToFog(val gx: Int, val gy: Int) : Goal
    }

    private sealed interface Scene {
        class RoomScene(val room: Room) : Scene
        class MapScene(val map: OutdoorMap) : Scene
    }

    var listener: Listener? = null

    val camera = Camera()

    /** Look of the player character (from the vocabulary; later from the story). */
    var playerLook = Look()

    /** Lookup function for characters (from the WorldState). */
    var npcProvider: (String) -> Npc? = { null }

    /** true while the player holds an item: a tap then prefers an object over a figure. */
    var itemSelected: () -> Boolean = { false }

    private var scene: Scene? = null

    // Player position in continuous tile coordinates (centre = i+0.5).
    private var px = 0.5f
    private var py = 0.5f

    private val path = ArrayDeque<Pair<Int, Int>>()
    private var goal: Goal? = null
    private var facingRight = true
    private var fromBehind = false
    private var lastMotion = 0L
    private var walkPhase = 0f
    private var lastFrame = 0L
    private val startTime = System.currentTimeMillis()

    private val walkSpeed = 3.2f // tiles per second

    // Picture caches of the static ground (terrain or floor+walls).
    // In memory, tied to the bound scene – never serialised.
    private class CachedPicture(val picture: Picture, val offX: Float, val offY: Float)

    private val parcelPictures = HashMap<String, CachedPicture>()
    private var parcelCacheState = -1
    private var roomPicture: CachedPicture? = null
    private var roomState = 0
    private var roomLight: RoomLight? = null
    private var mapDecor: MapDecor? = null
    private val mood = SceneMood()
    private val view = FloatArray(4)

    /** Frugal rendering: no light, no particles, no idle motion. */
    var simple: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // Short transitions: fade-in of a new location, tap ring, lifting of the fog.
    private var fadedInAt = 0L
    private var tapAt = 0L
    private var tapX = 0f
    private var tapY = 0f
    private val knownParcels = HashSet<String>()
    private var cleared: Parcel? = null
    private var clearedAt = 0L

    private val ambientTick = Runnable { postInvalidateOnAnimation() }

    // Touch distinction tap vs. pan vs. pinch zoom
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var panning = false
    private var multiTouch = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                camera.scaleBy(detector.scaleFactor, detector.focusX, detector.focusY)
                clampCamera()
                listener?.onPanModeChanged(true)
                postInvalidateOnAnimation()
                return true
            }
        },
    )

    /** Lets the Activity pause the animation loop in onPause. */
    var animate: Boolean = true
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation() else removeCallbacks(ambientTick)
        }

    /** Binds a room and places the player on [startTile] without animation. */
    fun bind(room: Room, startTile: Pair<Int, Int>) {
        bindScene(Scene.RoomScene(room), startTile)
    }

    /** Binds the outdoor map; [startTile] is a GLOBAL tile. */
    fun bindMap(map: OutdoorMap, startTile: Pair<Int, Int>) {
        bindScene(Scene.MapScene(map), startTile)
    }

    /** Discards the terrain pictures (after new parcels have manifested). */
    fun clearMapCache() {
        parcelPictures.clear()
        parcelCacheState = -1
        (scene as? Scene.MapScene)?.map?.parcels?.values?.toList()?.forEach { parcel ->
            if (knownParcels.add(parcel.id)) {
                cleared = parcel
                clearedAt = System.currentTimeMillis()
            }
        }
        invalidate()
    }

    private fun bindScene(newScene: Scene, startTile: Pair<Int, Int>) {
        scene = newScene
        px = startTile.first + 0.5f
        py = startTile.second + 0.5f
        path.clear()
        goal = null
        parcelPictures.clear()
        parcelCacheState = -1
        roomPicture = null
        roomLight = null
        mapDecor = null
        cleared = null
        fromBehind = false
        knownParcels.clear()
        (newScene as? Scene.MapScene)?.map?.parcels?.keys?.toList()?.let(knownParcels::addAll)
        fadedInAt = System.currentTimeMillis()
        camera.jumpTo(IsoMath.worldX(px, py), IsoMath.worldY(px, py))
        clampCamera()
        listener?.onPanModeChanged(false)
        invalidate()
    }

    fun playerTile(): Pair<Int, Int> = floor(px).toInt() to floor(py).toInt()

    /** Re-enable follow mode (chip „Zentrieren"). */
    fun recenterCamera() {
        camera.recenter()
        listener?.onPanModeChanged(false)
        postInvalidateOnAnimation()
    }

    // ---- Scene access ----------------------------------------------------------

    private fun walkableAt(tx: Int, ty: Int): Boolean = when (val s = scene) {
        is Scene.RoomScene -> s.room.walkable(tx, ty)
        is Scene.MapScene -> s.map.walkable(tx, ty)
        null -> false
    }

    /** Path bounds [minX, minY, maxXExcl, maxYExcl] of the current scene. */
    private fun pathBounds(): IntArray = when (val s = scene) {
        is Scene.RoomScene -> intArrayOf(0, 0, s.room.w, s.room.h)
        is Scene.MapScene -> s.map.bounds()
        null -> intArrayOf(0, 0, 0, 0)
    }

    private fun clampCamera() {
        when (val s = scene) {
            is Scene.RoomScene -> camera.clampToRoom(s.room.w, s.room.h)
            is Scene.MapScene -> {
                val b = s.map.bounds()
                camera.clampToBounds(
                    IsoMath.boundsMinX(b[0], b[3]),
                    IsoMath.boundsMaxX(b[2], b[1]),
                    IsoMath.boundsMinY(b[0], b[1]) - IsoMath.WALL_H,
                    IsoMath.boundsMaxY(b[2], b[3]),
                )
            }
            null -> {}
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        camera.viewW = w.toFloat()
        camera.viewH = h.toFloat()
        // Base zoom = display density; an already pinched factor is kept.
        val relative = if (camera.baseZoom > 0f) camera.zoom / camera.baseZoom else 1f
        camera.baseZoom = resources.displayMetrics.density
        camera.zoom = camera.baseZoom * relative.coerceIn(Camera.MIN_SCALE, Camera.MAX_SCALE)
        clampCamera()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                panning = false
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // From the second finger on the gesture counts as a pinch – no tap,
                // no one-finger pan any more until the next ACTION_DOWN.
                multiTouch = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (multiTouch || event.pointerCount > 1) {
                    lastX = event.x; lastY = event.y
                    return true
                }
                if (!panning && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    panning = true
                    listener?.onPanModeChanged(true)
                }
                if (panning) {
                    camera.panBy(event.x - lastX, event.y - lastY)
                    clampCamera()
                    postInvalidateOnAnimation()
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP -> {
                if (!panning && !multiTouch) handleTap(event.x, event.y)
                // Finger lifted: gesture over, the loop may come to rest.
                panning = false
                multiTouch = false
            }
        }
        return true
    }

    private fun handleTap(sx: Float, sy: Float) {
        val s = scene ?: return
        val wx = camera.worldXFromScreen(sx)
        val wy = camera.worldYFromScreen(sy)
        tapX = wx
        tapY = wy
        tapAt = System.currentTimeMillis()
        postInvalidateOnAnimation()

        // A tap ends pan mode – the camera follows again.
        camera.recenter()
        listener?.onPanModeChanged(false)

        when (s) {
            is Scene.RoomScene -> tapRoom(s.room, wx, wy)
            is Scene.MapScene -> tapMap(s.map, wx, wy)
        }
    }

    private fun tapRoom(r: Room, wx: Float, wy: Float) {
        when (val hit = pickEntity(r.npcIds.mapNotNull { npcProvider(it) }, r.props, wx, wy, itemSelected())) {
            is Npc -> return approachNpc(hit)
            is Prop -> return approachProp(hit)
        }

        val tile = IsoMath.pickTile(wx, wy, r.w, r.h) ?: return
        val door = r.doorAt(tile.first, tile.second)
        walkTo(tile, if (door != null) Goal.ToDoor(door) else null)
    }

    private fun tapMap(map: OutdoorMap, wx: Float, wy: Float) {
        // Snapshots: parcel generation mutates the map on the
        // IO thread – list copies keep the hit search stable.
        val parcelList = map.parcels.values.toList()
        val buildingList = map.buildings.values.toList()

        val npcs = parcelList.flatMap { it.npcIds }.mapNotNull { npcProvider(it) }
        when (val hit = pickEntity(npcs, parcelList.flatMap { it.props }, wx, wy, itemSelected())) {
            is Npc -> return approachNpc(hit)
            is Prop -> return approachProp(hit)
        }

        val building = buildingList.firstOrNull { hitsBuilding(it, wx, wy) }
        if (building != null) {
            approachBuilding(building)
            return
        }

        val tile = IsoMath.pickTileUnbounded(wx, wy)
        if (map.parcelForTile(tile.first, tile.second) == null) {
            // Tap into the fog: walk to the nearest gate edge and uncover land.
            approachFog(map, tile)
            return
        }
        map.buildingDoorAt(tile.first, tile.second)?.let { b ->
            approachBuilding(b)
            return
        }
        val frontier = map.frontierAt(tile.first, tile.second)
        walkTo(tile, frontier?.let { Goal.ToFog(it.first, it.second) })
    }


    /** Hit box of a building: all footprint tiles, raised by the body. */
    private fun hitsBuilding(b: Building, wx: Float, wy: Float): Boolean {
        val heightTiles = MapRenderer.totalHeight(b.style) / IsoMath.TILE_H + 0.5f
        for (ty in b.ty until b.ty + b.h) {
            for (tx in b.tx until b.tx + b.w) {
                if (hitsTile(tx, ty, wx, wy, heightTiles)) return true
            }
        }
        return false
    }

    // ---- Walk targets ----------------------------------------------------------

    private fun approachNpc(npc: Npc) {
        val b = pathBounds()
        val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), npc.tx to npc.ty)
        if (adj == null) {
            goal = null
            listener?.onBlockedTarget()
            return
        }
        goal = Goal.ToNpc(npc)
        walkPath(adj, immediate = adj.isEmpty())
    }

    private fun approachProp(prop: Prop) {
        val b = pathBounds()
        if (!prop.blocksTile) {
            // Walkable prop (e.g. a rug): walk directly onto the tile.
            goal = Goal.ToProp(prop)
            walkPath(
                Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), prop.tx to prop.ty),
                immediate = playerTile() == prop.tx to prop.ty,
            )
            return
        }
        val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), prop.tx to prop.ty)
        if (adj == null) {
            goal = null
            listener?.onBlockedTarget()
            return
        }
        goal = Goal.ToProp(prop)
        walkPath(adj, immediate = adj.isEmpty())
    }

    private fun approachBuilding(building: Building) {
        val b = pathBounds()
        val doorTile = building.doorTile()
        if (playerTile() == doorTile) {
            goal = Goal.ToBuilding(building)
            arrive()
            return
        }
        val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), doorTile)
        if (p.isEmpty()) {
            goal = null
            listener?.onBlockedTarget()
            return
        }
        goal = Goal.ToBuilding(building)
        walkPath(p, immediate = false)
    }

    /** Tap into the fog: walk to the nearest gate tile at the missing grid cell. */
    private fun approachFog(map: OutdoorMap, fogTile: Pair<Int, Int>) {
        val gx = Math.floorDiv(fogTile.first, Limits.PARCEL)
        val gy = Math.floorDiv(fogTile.second, Limits.PARCEL)
        if (map.parcelAt(gx, gy) != null) return

        // All walkable edge tiles of existing neighbours that border (gx,gy)
        val gates = mutableListOf<Pair<Int, Int>>()
        map.parcelAt(gx - 1, gy)?.let { p ->
            val tx = p.originTx() + Limits.PARCEL - 1
            for (ly in 0 until Limits.PARCEL) {
                val t = p.originTy() + ly
                if (map.walkable(tx, t)) gates.add(tx to t)
            }
        }
        map.parcelAt(gx + 1, gy)?.let { p ->
            val tx = p.originTx()
            for (ly in 0 until Limits.PARCEL) {
                val t = p.originTy() + ly
                if (map.walkable(tx, t)) gates.add(tx to t)
            }
        }
        map.parcelAt(gx, gy - 1)?.let { p ->
            val ty = p.originTy() + Limits.PARCEL - 1
            for (lx in 0 until Limits.PARCEL) {
                val t = p.originTx() + lx
                if (map.walkable(t, ty)) gates.add(t to ty)
            }
        }
        map.parcelAt(gx, gy + 1)?.let { p ->
            val ty = p.originTy()
            for (lx in 0 until Limits.PARCEL) {
                val t = p.originTx() + lx
                if (map.walkable(t, ty)) gates.add(t to ty)
            }
        }
        if (gates.isEmpty()) {
            listener?.onBlockedTarget()
            return
        }

        val start = playerTile()
        if (start in gates) {
            goal = Goal.ToFog(gx, gy)
            arrive()
            return
        }
        val b = pathBounds()
        val sorted = gates.sortedBy { abs(it.first - fogTile.first) + abs(it.second - fogTile.second) }
        for (gate in sorted) {
            val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, start, gate)
            if (p.isNotEmpty()) {
                goal = Goal.ToFog(gx, gy)
                walkPath(p, immediate = false)
                return
            }
        }
        listener?.onBlockedTarget()
    }

    private fun walkTo(tile: Pair<Int, Int>, goalOnTile: Goal?) {
        goal = goalOnTile
        if (tile == playerTile()) {
            if (goal == null) listener?.onWalkOnly() else arrive()
            return
        }
        val b = pathBounds()
        val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), tile)
        if (p.isEmpty()) {
            // Blocked/unreachable tile: walk up as close as possible
            // instead of reporting „Da kommst du nicht hin" right away.
            goal = null
            val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), tile)
            if (adj == null) {
                listener?.onBlockedTarget()
                return
            }
            if (adj.isEmpty()) return // already standing right next to it
            walkPath(adj, immediate = false)
            return
        }
        walkPath(p, immediate = false)
        if (goalOnTile == null) listener?.onWalkOnly()
    }

    private fun walkPath(newPath: List<Pair<Int, Int>>, immediate: Boolean) {
        path.clear()
        if (immediate) {
            arrive()
            return
        }
        if (newPath.isEmpty()) {
            goal = null
            listener?.onBlockedTarget()
            return
        }
        path.addAll(newPath)
        lastFrame = System.currentTimeMillis()
        postInvalidateOnAnimation()
    }

    private fun arrive() {
        when (val z = goal) {
            is Goal.ToProp -> {
                goal = null
                listener?.onPropReached(z.prop)
            }
            is Goal.ToNpc -> {
                goal = null
                listener?.onNpcReached(z.npc)
            }
            is Goal.ToDoor -> {
                goal = null
                listener?.onDoorReached(z.door)
            }
            is Goal.ToBuilding -> {
                goal = null
                listener?.onBuildingReached(z.building)
            }
            is Goal.ToFog -> {
                goal = null
                listener?.onFrontierReached(z.gx, z.gy)
            }
            null -> {}
        }
    }

    // ---- Drawing ----------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val s = scene ?: return
        val now = System.currentTimeMillis()
        val timeMs = now - startTime

        // Background in screen space
        val pal = when (s) {
            is Scene.RoomScene -> s.room.palette
            is Scene.MapScene -> s.map.parcelForTile(playerTile().first, playerTile().second)?.palette
                ?: Palette.MOOS
        }
        // Outdoors the fog fades into a hazy distance instead of into black.
        val haze = if (s is Scene.MapScene) 0.42f else 0f
        PaintKit.verticalGradient(
            canvas, 0f, 0f, width.toFloat(), height.toFloat(),
            PaintKit.mix(pal.bgTop, 0xFF7C78A4.toInt(), haze), PaintKit.mix(pal.bgBottom, 0xFF56527C.toInt(), haze),
        )

        // Advance movement
        val dt = if (lastFrame == 0L) 0f else (now - lastFrame).coerceAtMost(64L) / 1000f
        lastFrame = now
        stepMovement(dt)

        // The camera follows the player; remember whether it moved this frame.
        val camXBefore = camera.x
        val camYBefore = camera.y
        camera.follow(IsoMath.worldX(px, py), IsoMath.worldY(px, py), dt)
        clampCamera()
        val cameraIdle = abs(camera.x - camXBefore) < 0.05f && abs(camera.y - camYBefore) < 0.05f

        if (path.isNotEmpty()) lastMotion = now
        // Whoever stops turns back towards the viewer after a while.
        if (fromBehind && now - lastMotion > TURN_MS) fromBehind = false

        val labelScale = if (camera.zoom > 0f && camera.baseZoom > 0f) {
            (camera.baseZoom / camera.zoom).coerceAtLeast(1f)
        } else 1f

        val ambientVisible = when (s) {
            is Scene.RoomScene -> drawRoom(canvas, s.room, timeMs, labelScale)
            is Scene.MapScene -> drawMap(canvas, s.map, pal, timeMs, labelScale)
        }

        var transition = drawTap(canvas, now)
        if (now - fadedInAt < FADE_IN_MS) {
            transition = true
            val t = (now - fadedInAt) / FADE_IN_MS.toFloat()
            canvas.drawColor(PaintKit.withAlpha(0xFF080514.toInt(), ((1f - t) * (1f - t) * 255f).toInt().coerceIn(0, 255)))
        }

        scheduleNext(cameraIdle && !transition, ambientVisible || !simple)
    }

    /** Runs [block] in world coordinates. */
    private inline fun inWorld(canvas: Canvas, block: () -> Unit) {
        canvas.save()
        canvas.translate(camera.viewW / 2f, camera.viewH / 2f)
        canvas.scale(camera.zoom, camera.zoom)
        canvas.translate(-camera.x, -camera.y)
        block()
        canvas.restore()
    }

    /** A ring spreads out from the tap point – the feedback that the tap arrived. */
    private fun drawTap(canvas: Canvas, now: Long): Boolean {
        val t = (now - tapAt) / TAP_MS.toFloat()
        if (t !in 0f..1f) return false
        inWorld(canvas) {
            val r = IsoMath.TILE_W * (0.10f + 0.26f * t)
            canvas.drawOval(
                tapX - r, tapY - r / 2f, tapX + r, tapY + r / 2f,
                PaintKit.line(PaintKit.withAlpha(0xFFFFE9AE.toInt(), Particles.level(((1f - t) * 220f).toInt())), 2.6f),
            )
        }
        return true
    }

    /** Staged animation loop: vsync → ambient pace → standstill. */
    private fun scheduleNext(cameraIdle: Boolean, ambientVisible: Boolean) {
        removeCallbacks(ambientTick)
        if (!animate) return
        val motion = path.isNotEmpty() || panning || multiTouch
        when (FrameGate.mode(motion, cameraIdle, ambientVisible)) {
            FrameGate.Mode.VSYNC -> postInvalidateOnAnimation()
            FrameGate.Mode.AMBIENT -> postDelayed(ambientTick, AMBIENT_MS)
            FrameGate.Mode.IDLE -> {}
        }
    }

    private fun playerPose(timeMs: Long) = Pose(
        right = facingRight, fromBehind = fromBehind, walking = path.isNotEmpty(), phase = walkPhase,
        timeMs = if (simple) 0L else timeMs,
    )

    /** Characters turn towards the player character. */
    private fun npcPose(npc: Npc, timeMs: Long) = Pose(
        right = IsoMath.worldX(px, py) > IsoMath.tileCenterX(npc.tx, npc.ty),
        timeMs = if (simple) 0L else timeMs, quirk = npc.id.hashCode() and 15,
    )

    private fun drawPicture(canvas: Canvas, cached: CachedPicture) {
        canvas.save()
        canvas.translate(cached.offX, cached.offY)
        canvas.drawPicture(cached.picture)
        canvas.restore()
    }

    /** true if something animated is visible (keeps the ambient pace awake). */
    private fun drawRoom(canvas: Canvas, r: Room, timeMs: Long, labelScale: Float): Boolean {
        // Doors and lamps can change during play – then re-record floor, walls and light.
        val state = LightSources.state(r)
        if (state != roomState) {
            roomState = state
            roomPicture = null
            roomLight = null
        }
        val cached = roomPicture ?: recordRoom(r).also { roomPicture = it }
        val light = roomLight ?: RoomLight(r).also { roomLight = it }
        var animated = false

        inWorld(canvas) {
            drawPicture(canvas, cached)

            // Entities in painter order (props + characters + player)
            val entities = ArrayList<Pair<Float, () -> Unit>>(r.props.size + r.npcIds.size + 1)
            r.props.forEach { p ->
                if (FrameGate.propAnimated(p)) animated = true
                // Flat things first: one stands on a rug, one is not hidden behind it.
                val depth = if (p.type == PropType.TEPPICH) -1f else p.tx + p.ty + 0.9f
                entities.add(depth to {
                    light.aim(IsoMath.tileCenterX(p.tx, p.ty), IsoMath.tileCenterY(p.tx, p.ty))
                    PropPainter.draw(canvas, p, r.palette, timeMs, light.shadowX, light.shadowY)
                })
            }
            r.npcIds.mapNotNull { npcProvider(it) }.forEach { npc ->
                entities.add((npc.tx + npc.ty + 1f) to {
                    val x = IsoMath.tileCenterX(npc.tx, npc.ty)
                    val y = IsoMath.tileCenterY(npc.tx, npc.ty)
                    light.aim(x, y)
                    CharacterPainter.draw(canvas, npc.look, x, y, npcPose(npc, timeMs), light.shadowX, light.shadowY)
                })
            }
            entities.add((px + py) to {
                val x = IsoMath.worldX(px, py)
                val y = IsoMath.worldY(px, py)
                light.aim(x, y)
                CharacterPainter.draw(canvas, playerLook, x, y, playerPose(timeMs), light.shadowX, light.shadowY)
            })
            entities.sortBy { it.first }
            entities.forEach { it.second() }

            if (!simple) {
                light.draw(canvas, timeMs)
                // A touch of light around the player character: it does not get lost in dark corners.
                PaintKit.glow(canvas, IsoMath.worldX(px, py), IsoMath.worldY(px, py) - IsoMath.TILE_H * 0.5f, IsoMath.TILE_W * 1.1f, IsoMath.TILE_H * 1.5f, 0x24FFE2B4)
                light.sources.forEach { q ->
                    if (q.flicker >= 0.5f) Particles.sparks(canvas, q.floorX, q.floorY - q.height, IsoMath.TILE_W * 0.16f, IsoMath.TILE_H * 1.5f, 6, timeMs, q.color, 3200f)
                }
                Particles.hover(
                    canvas, IsoMath.roomMinX(r.h) * 0.8f, 0f, IsoMath.roomMaxX(r.w) * 0.8f, IsoMath.roomMaxY(r.w, r.h) * 0.8f,
                    14, timeMs, 0xFFFFF0D0.toInt(), 1.1f, blink = false,
                )
            }
        }
        if (!simple) mood.border(canvas, width.toFloat(), height.toFloat(), r.palette)
        // Door names last: nothing may cover them. When zooming in they grow
        // with the world (scale=1); only when zooming out is it compensated,
        // so that on screen they never shrink below a readable size.
        inWorld(canvas) { RoomRenderer.drawDoorLabels(canvas, r, timeMs, labelScale, moving = !simple) }
        return animated
    }

    /** true if something animated is visible (keeps the ambient pace awake). */
    private fun drawMap(canvas: Canvas, map: OutdoorMap, pal: Palette, timeMs: Long, labelScale: Float): Boolean {
        // Visible tile range from the camera viewport (frustum culling)
        val halfW = camera.viewW / (2f * camera.zoom)
        val halfH = camera.viewH / (2f * camera.zoom)
        view[0] = camera.x - halfW
        view[1] = camera.y - halfH
        view[2] = camera.x + halfW
        view[3] = camera.y + halfH
        val range = IsoMath.visibleTileRange(view[0], view[1], view[2], view[3])

        // Snapshots: parcel generation mutates the map on the
        // IO thread. New parcels also invalidate the neighbour pictures
        // (shores and path edges at the seam change with the new neighbour).
        val parcelList = map.parcels.values.toList()
        if (parcelList.size != parcelCacheState) {
            parcelPictures.clear()
            mapDecor = null
            parcelCacheState = parcelList.size
        }
        val decor = mapDecor ?: MapDecor(map).also { mapDecor = it }

        val visibleParcels = parcelList.filter { parcel ->
            val ox = parcel.originTx()
            val oy = parcel.originTy()
            ox + Limits.PARCEL >= range[0] && ox <= range[2] &&
                oy + Limits.PARCEL >= range[1] && oy <= range[3]
        }
        val buildings = map.buildings.values.toList().filter { b ->
            b.tx + b.w >= range[0] && b.tx <= range[2] && b.ty + b.h >= range[1] && b.ty <= range[3]
        }

        var animated = false
        inWorld(canvas) {
            visibleParcels.forEach { parcel -> drawPicture(canvas, parcelPictures.getOrPut(parcel.id) { recordParcel(map, parcel) }) }
            animated = MapRenderer.drawWaterGlint(canvas, decor, range, timeMs)
            animated = MapRenderer.drawBorder(canvas, decor, view, timeMs, moving = !simple) || animated

            val entities = ArrayList<Pair<Float, () -> Unit>>()
            visibleParcels.forEach { parcel ->
                parcel.props.forEach { p ->
                    if (FrameGate.propAnimated(p)) animated = true
                    val depth = if (p.type == PropType.TEPPICH) Float.NEGATIVE_INFINITY else p.tx + p.ty + 0.9f
                    entities.add(depth to { PropPainter.draw(canvas, p, parcel.palette, timeMs) })
                }
                parcel.npcIds.mapNotNull { npcProvider(it) }.forEach { npc ->
                    entities.add((npc.tx + npc.ty + 1f) to {
                        CharacterPainter.draw(canvas, npc.look, IsoMath.tileCenterX(npc.tx, npc.ty), IsoMath.tileCenterY(npc.tx, npc.ty), npcPose(npc, timeMs))
                    })
                }
            }
            buildings.forEach { b ->
                // Depth of the front corner, so that characters in front of the facade stay visible
                entities.add((b.tx + b.w - 1 + b.ty + b.h - 1 + 0.95f) to { MapRenderer.drawBuilding(canvas, b) })
            }
            entities.add((px + py) to {
                CharacterPainter.draw(canvas, playerLook, IsoMath.worldX(px, py), IsoMath.worldY(px, py), playerPose(timeMs))
            })
            entities.sortBy { it.first }
            entities.forEach { it.second() }

            if (!simple) cloudShadow(canvas, timeMs)
        }

        if (!simple) mood.outdoors(canvas, width.toFloat(), height.toFloat(), pal)
        // The fog glows by itself – it lies above the daylight, not below it.
        inWorld(canvas) {
            animated = MapRenderer.drawFog(canvas, decor, view, if (simple) 0L else timeMs) || animated
            drawClearing(canvas)
        }
        if (!simple) {
            inWorld(canvas) {
                buildings.forEach { MapRenderer.drawHouseLight(canvas, it, timeMs) }
                visibleParcels.forEach { parcel ->
                    parcel.props.forEach { p -> LightSources.from(p)?.let { RoomLight.glow(canvas, it, timeMs, 0.8f) } }
                }
                val night = pal == Palette.NACHT || pal == Palette.PURPUR
                Particles.hover(
                    canvas, view[0], view[1], view[2], view[3], if (night) 22 else 12, timeMs,
                    if (night) 0xFFE6FF8A.toInt() else 0xFFFFFAE0.toInt(), if (night) 1.9f else 1.3f, blink = night,
                )
            }
            mood.border(canvas, width.toFloat(), height.toFloat(), pal)
        }
        inWorld(canvas) {
            animated = MapRenderer.drawBuildingLabels(canvas, map, range, timeMs, labelScale, moving = !simple) || animated
        }
        return animated && !simple
    }

    /** Sluggish cloud shadows drift across the land. */
    private fun cloudShadow(canvas: Canvas, timeMs: Long) {
        val drift = timeMs * 0.011f
        val i0 = floor((view[0] - drift) / CLOUD_SPACING).toInt() - 1
        val i1 = floor((view[2] - drift) / CLOUD_SPACING).toInt() + 1
        val j0 = floor(view[1] / (CLOUD_SPACING * 0.6f)).toInt() - 1
        val j1 = floor(view[3] / (CLOUD_SPACING * 0.6f)).toInt() + 1
        for (j in j0..j1) for (i in i0..i1) {
            val h = TerrainPainter.hash(i, j)
            if (h % 3 == 0) continue
            val x = (i + (h % 97) / 97f) * CLOUD_SPACING + drift
            val y = (j + (h / 97 % 89) / 89f) * CLOUD_SPACING * 0.6f
            PaintKit.blot(canvas, x, y, 330f, 130f, 0x2A101C30)
            PaintKit.blot(canvas, x + 170f, y + 36f, 240f, 100f, 0x26101C30)
        }
    }

    /** Freshly discovered land: the fog above it retreats outwards and dissolves. */
    private fun drawClearing(canvas: Canvas) {
        val parcel = cleared ?: return
        val t = (System.currentTimeMillis() - clearedAt) / CLEAR_MS.toFloat()
        if (t >= 1f) {
            cleared = null
            return
        }
        val m = Limits.PARCEL / 2f
        val alpha = ((1f - t) * (1f - t) * 215f).toInt()
        for (i in 0 until Limits.PARCEL step 2) for (k in 0 until Limits.PARCEL step 2) {
            val u = parcel.originTx() + m + (i + 1 - m) * (1f + 0.5f * t)
            val v = parcel.originTy() + m + (k + 1 - m) * (1f + 0.5f * t)
            PaintKit.blot(canvas, IsoMath.worldX(u, v), IsoMath.worldY(u, v) - t * 30f, IsoMath.TILE_W * (1.35f + t), IsoMath.TILE_H * (1.5f + t), PaintKit.withAlpha(0xFFBCB8DE.toInt(), alpha))
        }
        postInvalidateOnAnimation()
    }

    /** Records the static terrain of a parcel into a Picture. */
    private fun recordParcel(map: OutdoorMap, parcel: Parcel): CachedPicture {
        val g = Limits.PARCEL
        val minWx = IsoMath.boundsMinX(parcel.originTx(), parcel.originTy() + g)
        val maxWx = IsoMath.boundsMaxX(parcel.originTx() + g, parcel.originTy())
        val minWy = IsoMath.boundsMinY(parcel.originTx(), parcel.originTy())
        val maxWy = IsoMath.boundsMaxY(parcel.originTx() + g, parcel.originTy() + g)
        val pad = IsoMath.TILE_W
        val picture = Picture()
        val c = picture.beginRecording(
            ceil(maxWx - minWx + 2 * pad).toInt(),
            ceil(maxWy - minWy + 2 * pad).toInt(),
        )
        c.translate(-minWx + pad, -minWy + pad)
        MapRenderer.drawParcelStatic(c, map, parcel)
        picture.endRecording()
        return CachedPicture(picture, minWx - pad, minWy - pad)
    }

    /** Records floor, door mats and walls of a room into a Picture. */
    private fun recordRoom(r: Room): CachedPicture {
        val minWx = IsoMath.roomMinX(r.h)
        val maxWx = IsoMath.roomMaxX(r.w)
        val minWy = IsoMath.roomMinY()
        val maxWy = IsoMath.roomMaxY(r.w, r.h)
        val pad = IsoMath.TILE_W
        val picture = Picture()
        val c = picture.beginRecording(
            ceil(maxWx - minWx + 2 * pad).toInt(),
            ceil(maxWy - minWy + 2 * pad).toInt(),
        )
        c.translate(-minWx + pad, -minWy + pad)
        RoomRenderer.drawFloor(c, r)
        RoomRenderer.drawDoorMarkers(c, r)
        RoomRenderer.drawWalls(c, r)
        picture.endRecording()
        return CachedPicture(picture, minWx - pad, minWy - pad)
    }

    companion object {
        /**
         * What a tap at world point (wx,wy) hits. Characters first (they stand
         * "in front of" props of equal rank) – unless the player holds an item,
         * then an object first. With several hits, not the frontmost one wins
         * but the one closest to the tap point – otherwise a front prop with its
         * tall hit box swallows taps on things behind it.
         */
        fun pickEntity(npcs: List<Npc>, props: List<Prop>, wx: Float, wy: Float, itemSelected: Boolean): Any? {
            val npc = npcs.filter { hitsTile(it.tx, it.ty, wx, wy) }.minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
            val prop = props.filter { hitsTile(it.tx, it.ty, wx, wy) }.minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
            return if (itemSelected) prop ?: npc else npc ?: prop
        }

        /** Hit box of an entity on tile (tx,ty) in world coordinates (incl. height). */
        private fun hitsTile(tx: Int, ty: Int, wx: Float, wy: Float, heightTiles: Float = HIT_HEIGHT): Boolean {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty)
            return abs(wx - cx) <= IsoMath.TILE_W * 0.35f &&
                wy >= cy - IsoMath.TILE_H * heightTiles && wy <= cy + IsoMath.TILE_H * 0.45f
        }

        /** Distance of the tap point to the visible sprite centre of an entity. */
        private fun hitDistance(tx: Int, ty: Int, wx: Float, wy: Float): Float {
            val cx = IsoMath.tileCenterX(tx, ty)
            val cy = IsoMath.tileCenterY(tx, ty) - IsoMath.TILE_H * 0.5f
            return hypot(wx - cx, wy - cy)
        }

        /** Vertical extent of the hit box in tile heights (sprites are tall). */
        const val HIT_HEIGHT = 1.15f

        /** Pace of the ambient mode (shimmer/water) in milliseconds. */
        const val AMBIENT_MS = 100L

        const val FADE_IN_MS = 420L
        const val TAP_MS = 420L
        const val CLEAR_MS = 1800L
        const val TURN_MS = 2600L
        const val CLOUD_SPACING = 1150f
    }

    private fun stepMovement(dt: Float) {
        val next = path.firstOrNull() ?: return
        val tcx = next.first + 0.5f
        val tcy = next.second + 0.5f
        val dx = tcx - px
        val dy = tcy - py
        val dist = hypot(dx, dy)
        val step = walkSpeed * dt
        val stepsBefore = (walkPhase / PI).toInt()
        walkPhase += dt * 10f
        if ((walkPhase / PI).toInt() != stepsBefore) {
            val (tx, ty) = playerTile()
            listener?.onFootstep(tx, ty)
        }

        // Derive the facing direction from the direction of movement in world x
        val worldDx = IsoMath.worldX(tcx, tcy) - IsoMath.worldX(px, py)
        if (abs(worldDx) > 0.01f) facingRight = worldDx >= 0f
        val worldDy = IsoMath.worldY(tcx, tcy) - IsoMath.worldY(px, py)
        if (abs(worldDy) > 0.01f) fromBehind = worldDy < 0f

        if (dist <= step || dist < 0.001f) {
            px = tcx
            py = tcy
            path.removeFirst()
            if (path.isEmpty()) arrive()
        } else {
            px += dx / dist * step
            py += dy / dist * step
        }
    }
}
