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
 * Die isometrische Spielfläche. Wie Kap-Krakenzahns SceneView eine reine
 * View/Canvas-Lösung — aber mit Kachel-Pfadfindung und einer Kamera, sodass
 * Räume größer als das Display sein können: Tippen = laufen/interagieren,
 * Ziehen = Ansicht schwenken.
 *
 * Zwei Szenen teilen sich dieselbe Mechanik: ein [Room] (Innenraum, lokale
 * Kacheln ab 0,0) oder die [OutdoorMap] (Außenkarte, GLOBALE Kacheln, auch
 * negativ). Dank der linearen Iso-Mathematik brauchen Pfadfindung,
 * Treffer-Tests und Malreihenfolge keinerlei Sonderfälle — nur Begehbarkeit
 * und Grenzen kommen aus der jeweiligen Szene.
 *
 * Performance: Das statische Gelände (Boden, Wände bzw. Parzellen-Terrain)
 * wird je Ort einmal in ein [Picture] aufgenommen und danach nur noch
 * abgespielt; die Animationsschleife tickt gestuft ([FrameGate]) — volle
 * Bildrate nur bei Bewegung, gemächlicher Takt für Atmen, Feuer und Nebel,
 * völliger Stillstand bei [einfach]er Grafik ohne sichtbare Animation.
 */
class IsoView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        /** Spieler ist bei einer Requisite angekommen. */
        fun onPropReached(prop: Prop)

        /** Spieler steht auf einer Türkachel (Innenraum). */
        fun onDoorReached(door: Door)

        /** Spieler ist bei einer Figur angekommen. */
        fun onNpcReached(npc: Npc) {}

        /** Spieler steht vor der Eingangstür eines Gebäudes (Außenkarte). */
        fun onBuildingReached(building: Building) {}

        /** Spieler steht an einem Nebelrand — dahinter fehlt Parzelle (gx,gy). */
        fun onFrontierReached(gx: Int, gy: Int) {}

        /** Leere Kachel angetippt (nur Laufen). */
        fun onWalkOnly() {}

        /** Ziel ist unerreichbar (kein Pfad). */
        fun onBlockedTarget() {}

        /** Die Spielfigur setzt auf dieser Kachel einen Fuß auf (fürs Schrittgeräusch). */
        fun onSchritt(tx: Int, ty: Int) {}

        /** Kamera-Schwenkmodus betreten/verlassen (für den „Zentrieren"-Chip). */
        fun onPanModeChanged(panning: Boolean) {}
    }

    /** Wohin der aktuelle Lauf führt — wird bei Ankunft aufgelöst. */
    private sealed interface Ziel {
        class ZuProp(val prop: Prop) : Ziel
        class ZuDoor(val door: Door) : Ziel
        class ZuNpc(val npc: Npc) : Ziel
        class ZuGebaeude(val building: Building) : Ziel
        class ZuNebel(val gx: Int, val gy: Int) : Ziel
    }

    private sealed interface Szene {
        class Raum(val room: Room) : Szene
        class Karte(val map: OutdoorMap) : Szene
    }

    var listener: Listener? = null

    val camera = Camera()

    /** Aussehen der Spielfigur (aus dem Vokabular; später aus der Story). */
    var playerLook = Look()

    /** Nachschlagefunktion für Figuren (aus dem WorldState). */
    var npcProvider: (String) -> Npc? = { null }

    private var szene: Szene? = null

    // Spielerposition in kontinuierlichen Kachel-Koordinaten (Mitte = i+0.5).
    private var px = 0.5f
    private var py = 0.5f

    private val path = ArrayDeque<Pair<Int, Int>>()
    private var ziel: Ziel? = null
    private var facingRight = true
    private var vonHinten = false
    private var letzteBewegung = 0L
    private var walkPhase = 0f
    private var lastFrame = 0L
    private val startTime = System.currentTimeMillis()

    private val walkSpeed = 3.2f // Kacheln pro Sekunde

    // Picture-Caches des statischen Untergrunds (Terrain bzw. Boden+Wände).
    // In-Memory, an die gebundene Szene geknüpft — nie serialisiert.
    private class CachedPicture(val picture: Picture, val offX: Float, val offY: Float)

    private val parcelPictures = HashMap<String, CachedPicture>()
    private var parcelCacheStand = -1
    private var roomPicture: CachedPicture? = null
    private var roomStand = 0
    private var raumlicht: Raumlicht? = null
    private var schmuck: Kartenschmuck? = null
    private val stimmung = Bildstimmung()
    private val sicht = FloatArray(4)

    /** Sparsame Darstellung: kein Licht, keine Teilchen, keine Ruhebewegung. */
    var einfach: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // Kurze Übergänge: Aufblenden eines neuen Orts, Tipp-Ring, Lichten des Nebels.
    private var aufgeblendetAb = 0L
    private var tippAb = 0L
    private var tippX = 0f
    private var tippY = 0f
    private val bekannteParzellen = HashSet<String>()
    private var gelichtet: Parcel? = null
    private var gelichtetAb = 0L

    private val ambientTick = Runnable { postInvalidateOnAnimation() }

    // Touch-Unterscheidung Tipp vs. Schwenken vs. Pinch-Zoom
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

    /** Erlaubt der Activity, die Animationsschleife bei onPause anzuhalten. */
    var animate: Boolean = true
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation() else removeCallbacks(ambientTick)
        }

    /** Bindet einen Raum und setzt den Spieler ohne Animation auf [startTile]. */
    fun bind(room: Room, startTile: Pair<Int, Int>) {
        bindSzene(Szene.Raum(room), startTile)
    }

    /** Bindet die Außenkarte; [startTile] ist eine GLOBALE Kachel. */
    fun bindKarte(map: OutdoorMap, startTile: Pair<Int, Int>) {
        bindSzene(Szene.Karte(map), startTile)
    }

    /** Wirft die Terrain-Pictures weg (nach dem Manifestieren neuer Parzellen). */
    fun kartenCacheLeeren() {
        parcelPictures.clear()
        parcelCacheStand = -1
        (szene as? Szene.Karte)?.map?.parcels?.values?.toList()?.forEach { parcel ->
            if (bekannteParzellen.add(parcel.id)) {
                gelichtet = parcel
                gelichtetAb = System.currentTimeMillis()
            }
        }
        invalidate()
    }

    private fun bindSzene(neu: Szene, startTile: Pair<Int, Int>) {
        szene = neu
        px = startTile.first + 0.5f
        py = startTile.second + 0.5f
        path.clear()
        ziel = null
        parcelPictures.clear()
        parcelCacheStand = -1
        roomPicture = null
        raumlicht = null
        schmuck = null
        gelichtet = null
        vonHinten = false
        bekannteParzellen.clear()
        (neu as? Szene.Karte)?.map?.parcels?.keys?.toList()?.let(bekannteParzellen::addAll)
        aufgeblendetAb = System.currentTimeMillis()
        camera.jumpTo(IsoMath.worldX(px, py), IsoMath.worldY(px, py))
        clampCamera()
        listener?.onPanModeChanged(false)
        invalidate()
    }

    fun playerTile(): Pair<Int, Int> = floor(px).toInt() to floor(py).toInt()

    /** Follow-Modus wieder aktivieren (Chip „Zentrieren"). */
    fun recenterCamera() {
        camera.recenter()
        listener?.onPanModeChanged(false)
        postInvalidateOnAnimation()
    }

    // ---- Szenen-Zugriffe -------------------------------------------------------

    private fun walkableAt(tx: Int, ty: Int): Boolean = when (val s = szene) {
        is Szene.Raum -> s.room.walkable(tx, ty)
        is Szene.Karte -> s.map.walkable(tx, ty)
        null -> false
    }

    /** Pfadgrenzen [minX, minY, maxXExkl, maxYExkl] der aktuellen Szene. */
    private fun pathBounds(): IntArray = when (val s = szene) {
        is Szene.Raum -> intArrayOf(0, 0, s.room.w, s.room.h)
        is Szene.Karte -> s.map.bounds()
        null -> intArrayOf(0, 0, 0, 0)
    }

    private fun clampCamera() {
        when (val s = szene) {
            is Szene.Raum -> camera.clampToRoom(s.room.w, s.room.h)
            is Szene.Karte -> {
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
        // Basiszoom = Displaydichte; ein bereits gepinchter Faktor bleibt erhalten.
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
                // Ab dem zweiten Finger zählt die Geste als Pinch — kein Tap,
                // kein Ein-Finger-Schwenk mehr bis zum nächsten ACTION_DOWN.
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
                // Finger weg: Geste beendet, die Schleife darf zur Ruhe kommen.
                panning = false
                multiTouch = false
            }
        }
        return true
    }

    private fun handleTap(sx: Float, sy: Float) {
        val s = szene ?: return
        val wx = camera.worldXFromScreen(sx)
        val wy = camera.worldYFromScreen(sy)
        tippX = wx
        tippY = wy
        tippAb = System.currentTimeMillis()
        postInvalidateOnAnimation()

        // Tippen beendet den Schwenkmodus — Kamera folgt wieder.
        camera.recenter()
        listener?.onPanModeChanged(false)

        when (s) {
            is Szene.Raum -> tapRaum(s.room, wx, wy)
            is Szene.Karte -> tapKarte(s.map, wx, wy)
        }
    }

    private fun tapRaum(r: Room, wx: Float, wy: Float) {
        // Figuren zuerst (stehen „vor" gleichrangigen Requisiten). Bei mehreren
        // Treffern gewinnt nicht das vorderste, sondern das dem Tipp-Punkt
        // nächstgelegene — sonst schluckt eine vordere Requisite mit ihrer
        // hohen Trefferbox Taps auf Dinge/Kacheln dahinter.
        val npc = r.npcIds.mapNotNull { npcProvider(it) }
            .filter { hitsTile(it.tx, it.ty, wx, wy) }
            .minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
        if (npc != null) {
            approachNpc(npc)
            return
        }

        val prop = r.props
            .filter { hitsTile(it.tx, it.ty, wx, wy) }
            .minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
        if (prop != null) {
            approachProp(prop)
            return
        }

        val tile = IsoMath.pickTile(wx, wy, r.w, r.h) ?: return
        val door = r.doorAt(tile.first, tile.second)
        walkTo(tile, if (door != null) Ziel.ZuDoor(door) else null)
    }

    private fun tapKarte(map: OutdoorMap, wx: Float, wy: Float) {
        // Schnappschüsse: Die Parzellen-Generierung mutiert die Karte auf dem
        // IO-Thread — Listenkopien halten die Treffersuche stabil.
        val parcelListe = map.parcels.values.toList()
        val gebaeudeListe = map.buildings.values.toList()

        val npc = parcelListe.asSequence()
            .flatMap { it.npcIds.asSequence() }.mapNotNull { npcProvider(it) }
            .filter { hitsTile(it.tx, it.ty, wx, wy) }
            .minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
        if (npc != null) {
            approachNpc(npc)
            return
        }

        val prop = parcelListe.asSequence().flatMap { it.props.asSequence() }
            .filter { hitsTile(it.tx, it.ty, wx, wy) }
            .minByOrNull { hitDistance(it.tx, it.ty, wx, wy) }
        if (prop != null) {
            approachProp(prop)
            return
        }

        val building = gebaeudeListe.firstOrNull { hitsBuilding(it, wx, wy) }
        if (building != null) {
            approachBuilding(building)
            return
        }

        val tile = IsoMath.pickTileUnbounded(wx, wy)
        if (map.parcelForTile(tile.first, tile.second) == null) {
            // Tap in den Nebel: zum nächsten Torrand laufen und Land aufdecken.
            approachFog(map, tile)
            return
        }
        map.buildingDoorAt(tile.first, tile.second)?.let { b ->
            approachBuilding(b)
            return
        }
        val frontier = map.frontierAt(tile.first, tile.second)
        walkTo(tile, frontier?.let { Ziel.ZuNebel(it.first, it.second) })
    }

    /** Trefferbox einer Entität auf Kachel (tx,ty) in Weltkoordinaten (inkl. Höhe). */
    private fun hitsTile(tx: Int, ty: Int, wx: Float, wy: Float, heightTiles: Float = HIT_HEIGHT): Boolean {
        val cx = IsoMath.tileCenterX(tx, ty)
        val cy = IsoMath.tileCenterY(tx, ty)
        return abs(wx - cx) <= IsoMath.TILE_W * 0.35f &&
            wy >= cy - IsoMath.TILE_H * heightTiles && wy <= cy + IsoMath.TILE_H * 0.45f
    }

    /** Abstand des Tipp-Punkts zur sichtbaren Sprite-Mitte einer Entität. */
    private fun hitDistance(tx: Int, ty: Int, wx: Float, wy: Float): Float {
        val cx = IsoMath.tileCenterX(tx, ty)
        val cy = IsoMath.tileCenterY(tx, ty) - IsoMath.TILE_H * 0.5f
        return hypot(wx - cx, wy - cy)
    }

    /** Trefferbox eines Gebäudes: alle Grundriss-Kacheln, erhöht um den Körper. */
    private fun hitsBuilding(b: Building, wx: Float, wy: Float): Boolean {
        val heightTiles = MapRenderer.gesamtHoehe(b.stil) / IsoMath.TILE_H + 0.5f
        for (ty in b.ty until b.ty + b.h) {
            for (tx in b.tx until b.tx + b.w) {
                if (hitsTile(tx, ty, wx, wy, heightTiles)) return true
            }
        }
        return false
    }

    // ---- Laufziele -------------------------------------------------------------

    private fun approachNpc(npc: Npc) {
        val b = pathBounds()
        val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), npc.tx to npc.ty)
        if (adj == null) {
            ziel = null
            listener?.onBlockedTarget()
            return
        }
        ziel = Ziel.ZuNpc(npc)
        walkPath(adj, immediate = adj.isEmpty())
    }

    private fun approachProp(prop: Prop) {
        val b = pathBounds()
        if (!prop.blocksTile) {
            // Begehbare Requisite (z. B. Teppich): direkt auf die Kachel laufen.
            ziel = Ziel.ZuProp(prop)
            walkPath(
                Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), prop.tx to prop.ty),
                immediate = playerTile() == prop.tx to prop.ty,
            )
            return
        }
        val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), prop.tx to prop.ty)
        if (adj == null) {
            ziel = null
            listener?.onBlockedTarget()
            return
        }
        ziel = Ziel.ZuProp(prop)
        walkPath(adj, immediate = adj.isEmpty())
    }

    private fun approachBuilding(building: Building) {
        val b = pathBounds()
        val doorTile = building.doorTile()
        if (playerTile() == doorTile) {
            ziel = Ziel.ZuGebaeude(building)
            arrive()
            return
        }
        val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), doorTile)
        if (p.isEmpty()) {
            ziel = null
            listener?.onBlockedTarget()
            return
        }
        ziel = Ziel.ZuGebaeude(building)
        walkPath(p, immediate = false)
    }

    /** Tap in den Nebel: zur nächstgelegenen Torkachel am fehlenden Raster laufen. */
    private fun approachFog(map: OutdoorMap, fogTile: Pair<Int, Int>) {
        val gx = Math.floorDiv(fogTile.first, Limits.PARZELLE)
        val gy = Math.floorDiv(fogTile.second, Limits.PARZELLE)
        if (map.parcelAt(gx, gy) != null) return

        // Alle begehbaren Randkacheln existierender Nachbarn, die an (gx,gy) grenzen
        val gates = mutableListOf<Pair<Int, Int>>()
        map.parcelAt(gx - 1, gy)?.let { p ->
            val tx = p.originTx() + Limits.PARZELLE - 1
            for (ly in 0 until Limits.PARZELLE) {
                val t = p.originTy() + ly
                if (map.walkable(tx, t)) gates.add(tx to t)
            }
        }
        map.parcelAt(gx + 1, gy)?.let { p ->
            val tx = p.originTx()
            for (ly in 0 until Limits.PARZELLE) {
                val t = p.originTy() + ly
                if (map.walkable(tx, t)) gates.add(tx to t)
            }
        }
        map.parcelAt(gx, gy - 1)?.let { p ->
            val ty = p.originTy() + Limits.PARZELLE - 1
            for (lx in 0 until Limits.PARZELLE) {
                val t = p.originTx() + lx
                if (map.walkable(t, ty)) gates.add(t to ty)
            }
        }
        map.parcelAt(gx, gy + 1)?.let { p ->
            val ty = p.originTy()
            for (lx in 0 until Limits.PARZELLE) {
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
            ziel = Ziel.ZuNebel(gx, gy)
            arrive()
            return
        }
        val b = pathBounds()
        val sortiert = gates.sortedBy { abs(it.first - fogTile.first) + abs(it.second - fogTile.second) }
        for (gate in sortiert) {
            val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, start, gate)
            if (p.isNotEmpty()) {
                ziel = Ziel.ZuNebel(gx, gy)
                walkPath(p, immediate = false)
                return
            }
        }
        listener?.onBlockedTarget()
    }

    private fun walkTo(tile: Pair<Int, Int>, zielAufKachel: Ziel?) {
        ziel = zielAufKachel
        if (tile == playerTile()) {
            if (ziel == null) listener?.onWalkOnly() else arrive()
            return
        }
        val b = pathBounds()
        val p = Pathfinder.findPath(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), tile)
        if (p.isEmpty()) {
            // Blockierte/unerreichbare Kachel: so nah wie möglich heranlaufen,
            // statt sofort „Da kommst du nicht hin" zu melden.
            ziel = null
            val adj = Pathfinder.findPathAdjacent(b[0], b[1], b[2], b[3], ::walkableAt, playerTile(), tile)
            if (adj == null) {
                listener?.onBlockedTarget()
                return
            }
            if (adj.isEmpty()) return // steht bereits direkt daneben
            walkPath(adj, immediate = false)
            return
        }
        walkPath(p, immediate = false)
        if (zielAufKachel == null) listener?.onWalkOnly()
    }

    private fun walkPath(newPath: List<Pair<Int, Int>>, immediate: Boolean) {
        path.clear()
        if (immediate) {
            arrive()
            return
        }
        if (newPath.isEmpty()) {
            ziel = null
            listener?.onBlockedTarget()
            return
        }
        path.addAll(newPath)
        lastFrame = System.currentTimeMillis()
        postInvalidateOnAnimation()
    }

    private fun arrive() {
        when (val z = ziel) {
            is Ziel.ZuProp -> {
                ziel = null
                listener?.onPropReached(z.prop)
            }
            is Ziel.ZuNpc -> {
                ziel = null
                listener?.onNpcReached(z.npc)
            }
            is Ziel.ZuDoor -> {
                ziel = null
                listener?.onDoorReached(z.door)
            }
            is Ziel.ZuGebaeude -> {
                ziel = null
                listener?.onBuildingReached(z.building)
            }
            is Ziel.ZuNebel -> {
                ziel = null
                listener?.onFrontierReached(z.gx, z.gy)
            }
            null -> {}
        }
    }

    // ---- Zeichnen ---------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val s = szene ?: return
        val now = System.currentTimeMillis()
        val timeMs = now - startTime

        // Hintergrund im Bildschirmraum
        val pal = when (s) {
            is Szene.Raum -> s.room.palette
            is Szene.Karte -> s.map.parcelForTile(playerTile().first, playerTile().second)?.palette
                ?: Palette.MOOS
        }
        // Draußen verliert sich der Nebel in dunstiger Ferne statt im Schwarzen.
        val dunst = if (s is Szene.Karte) 0.42f else 0f
        PaintKit.verticalGradient(
            canvas, 0f, 0f, width.toFloat(), height.toFloat(),
            PaintKit.mix(pal.bgTop, 0xFF7C78A4.toInt(), dunst), PaintKit.mix(pal.bgBottom, 0xFF56527C.toInt(), dunst),
        )

        // Bewegung fortschreiben
        val dt = if (lastFrame == 0L) 0f else (now - lastFrame).coerceAtMost(64L) / 1000f
        lastFrame = now
        stepMovement(dt)

        // Kamera folgt dem Spieler; merken, ob sie sich diesen Frame bewegt hat.
        val camXVorher = camera.x
        val camYVorher = camera.y
        camera.follow(IsoMath.worldX(px, py), IsoMath.worldY(px, py), dt)
        clampCamera()
        val kameraRuht = abs(camera.x - camXVorher) < 0.05f && abs(camera.y - camYVorher) < 0.05f

        if (path.isNotEmpty()) letzteBewegung = now
        // Wer stehen bleibt, dreht sich nach einer Weile wieder zum Betrachter.
        if (vonHinten && now - letzteBewegung > UMDREHEN_MS) vonHinten = false

        val labelScale = if (camera.zoom > 0f && camera.baseZoom > 0f) {
            (camera.baseZoom / camera.zoom).coerceAtLeast(1f)
        } else 1f

        val ambientSichtbar = when (s) {
            is Szene.Raum -> drawRaum(canvas, s.room, timeMs, labelScale)
            is Szene.Karte -> drawKarte(canvas, s.map, pal, timeMs, labelScale)
        }

        var uebergang = drawTipp(canvas, now)
        if (now - aufgeblendetAb < AUFBLENDEN_MS) {
            uebergang = true
            val t = (now - aufgeblendetAb) / AUFBLENDEN_MS.toFloat()
            canvas.drawColor(PaintKit.withAlpha(0xFF080514.toInt(), ((1f - t) * (1f - t) * 255f).toInt().coerceIn(0, 255)))
        }

        scheduleNext(kameraRuht && !uebergang, ambientSichtbar || !einfach)
    }

    /** Führt [malen] in Weltkoordinaten aus. */
    private inline fun inDerWelt(canvas: Canvas, malen: () -> Unit) {
        canvas.save()
        canvas.translate(camera.viewW / 2f, camera.viewH / 2f)
        canvas.scale(camera.zoom, camera.zoom)
        canvas.translate(-camera.x, -camera.y)
        malen()
        canvas.restore()
    }

    /** Ein Ring läuft vom Tipp-Punkt weg — die Rückmeldung, dass der Tipp ankam. */
    private fun drawTipp(canvas: Canvas, now: Long): Boolean {
        val t = (now - tippAb) / TIPP_MS.toFloat()
        if (t !in 0f..1f) return false
        inDerWelt(canvas) {
            val r = IsoMath.TILE_W * (0.10f + 0.26f * t)
            canvas.drawOval(
                tippX - r, tippY - r / 2f, tippX + r, tippY + r / 2f,
                PaintKit.line(PaintKit.withAlpha(0xFFFFE9AE.toInt(), Teilchen.stufe(((1f - t) * 220f).toInt())), 2.6f),
            )
        }
        return true
    }

    /** Gestufte Animationsschleife: vsync → Ambient-Takt → Stillstand. */
    private fun scheduleNext(kameraRuht: Boolean, ambientSichtbar: Boolean) {
        removeCallbacks(ambientTick)
        if (!animate) return
        val bewegung = path.isNotEmpty() || panning || multiTouch
        when (FrameGate.modus(bewegung, kameraRuht, ambientSichtbar)) {
            FrameGate.Modus.VSYNC -> postInvalidateOnAnimation()
            FrameGate.Modus.AMBIENT -> postDelayed(ambientTick, AMBIENT_MS)
            FrameGate.Modus.IDLE -> {}
        }
    }

    private fun spielerHaltung(timeMs: Long) = Haltung(
        rechts = facingRight, vonHinten = vonHinten, geht = path.isNotEmpty(), phase = walkPhase,
        zeitMs = if (einfach) 0L else timeMs,
    )

    /** Figuren wenden sich der Spielfigur zu. */
    private fun npcHaltung(npc: Npc, timeMs: Long) = Haltung(
        rechts = IsoMath.worldX(px, py) > IsoMath.tileCenterX(npc.tx, npc.ty),
        zeitMs = if (einfach) 0L else timeMs, eigenart = npc.id.hashCode() and 15,
    )

    private fun drawPicture(canvas: Canvas, cached: CachedPicture) {
        canvas.save()
        canvas.translate(cached.offX, cached.offY)
        canvas.drawPicture(cached.picture)
        canvas.restore()
    }

    /** true, wenn Animiertes sichtbar ist (hält den Ambient-Takt wach). */
    private fun drawRaum(canvas: Canvas, r: Room, timeMs: Long, labelScale: Float): Boolean {
        // Türen und Lampen können sich im Spiel ändern — dann Boden, Wände und Licht neu aufnehmen.
        val stand = Lichtquellen.stand(r)
        if (stand != roomStand) {
            roomStand = stand
            roomPicture = null
            raumlicht = null
        }
        val cached = roomPicture ?: recordRoom(r).also { roomPicture = it }
        val licht = raumlicht ?: Raumlicht(r).also { raumlicht = it }
        var animiert = false

        inDerWelt(canvas) {
            drawPicture(canvas, cached)

            // Entities in Painter-Reihenfolge (Requisiten + Figuren + Spieler)
            val entities = ArrayList<Pair<Float, () -> Unit>>(r.props.size + r.npcIds.size + 1)
            r.props.forEach { p ->
                if (FrameGate.propAnimiert(p)) animiert = true
                // Flaches zuerst: Auf einem Teppich steht man, man steckt nicht dahinter.
                val tiefe = if (p.type == PropType.TEPPICH) -1f else p.tx + p.ty + 0.9f
                entities.add(tiefe to {
                    licht.richten(IsoMath.tileCenterX(p.tx, p.ty), IsoMath.tileCenterY(p.tx, p.ty))
                    PropPainter.draw(canvas, p, r.palette, timeMs, licht.schattenX, licht.schattenY)
                })
            }
            r.npcIds.mapNotNull { npcProvider(it) }.forEach { npc ->
                entities.add((npc.tx + npc.ty + 1f) to {
                    val x = IsoMath.tileCenterX(npc.tx, npc.ty)
                    val y = IsoMath.tileCenterY(npc.tx, npc.ty)
                    licht.richten(x, y)
                    CharacterPainter.draw(canvas, npc.look, x, y, npcHaltung(npc, timeMs), licht.schattenX, licht.schattenY)
                })
            }
            entities.add((px + py) to {
                val x = IsoMath.worldX(px, py)
                val y = IsoMath.worldY(px, py)
                licht.richten(x, y)
                CharacterPainter.draw(canvas, playerLook, x, y, spielerHaltung(timeMs), licht.schattenX, licht.schattenY)
            })
            entities.sortBy { it.first }
            entities.forEach { it.second() }

            if (!einfach) {
                licht.zeichnen(canvas, timeMs)
                // Ein Hauch Licht um die Spielfigur: In dunklen Ecken geht sie nicht verloren.
                PaintKit.schein(canvas, IsoMath.worldX(px, py), IsoMath.worldY(px, py) - IsoMath.TILE_H * 0.5f, IsoMath.TILE_W * 1.1f, IsoMath.TILE_H * 1.5f, 0x24FFE2B4)
                licht.quellen.forEach { q ->
                    if (q.flackern >= 0.5f) Teilchen.funken(canvas, q.bodenX, q.bodenY - q.hoehe, IsoMath.TILE_W * 0.16f, IsoMath.TILE_H * 1.5f, 6, timeMs, q.farbe, 3200f)
                }
                Teilchen.schweben(
                    canvas, IsoMath.roomMinX(r.h) * 0.8f, 0f, IsoMath.roomMaxX(r.w) * 0.8f, IsoMath.roomMaxY(r.w, r.h) * 0.8f,
                    14, timeMs, 0xFFFFF0D0.toInt(), 1.1f, blinken = false,
                )
            }
        }
        if (!einfach) stimmung.rand(canvas, width.toFloat(), height.toFloat(), r.palette)
        // Türnamen zuletzt: nichts darf sie verdecken. Beim Ranzoomen wachsen
        // sie mit der Welt mit (scale=1); nur beim Rauszoomen wird kompensiert,
        // damit sie am Bildschirm nie unter die lesbare Größe schrumpfen.
        inDerWelt(canvas) { RoomRenderer.drawDoorLabels(canvas, r, timeMs, labelScale, bewegt = !einfach) }
        return animiert
    }

    /** true, wenn Animiertes sichtbar ist (hält den Ambient-Takt wach). */
    private fun drawKarte(canvas: Canvas, map: OutdoorMap, pal: Palette, timeMs: Long, labelScale: Float): Boolean {
        // Sichtbarer Kachelbereich aus dem Kamera-Ausschnitt (Frustum-Culling)
        val halfW = camera.viewW / (2f * camera.zoom)
        val halfH = camera.viewH / (2f * camera.zoom)
        sicht[0] = camera.x - halfW
        sicht[1] = camera.y - halfH
        sicht[2] = camera.x + halfW
        sicht[3] = camera.y + halfH
        val range = IsoMath.visibleTileRange(sicht[0], sicht[1], sicht[2], sicht[3])

        // Schnappschüsse: Die Parzellen-Generierung mutiert die Karte auf dem
        // IO-Thread. Neue Parzellen invalidieren zudem die Nachbar-Pictures
        // (Ufer und Wegränder an der Naht ändern sich mit dem neuen Nachbarn).
        val parcelListe = map.parcels.values.toList()
        if (parcelListe.size != parcelCacheStand) {
            parcelPictures.clear()
            schmuck = null
            parcelCacheStand = parcelListe.size
        }
        val deko = schmuck ?: Kartenschmuck(map).also { schmuck = it }

        val sichtbareParzellen = parcelListe.filter { parcel ->
            val ox = parcel.originTx()
            val oy = parcel.originTy()
            ox + Limits.PARZELLE >= range[0] && ox <= range[2] &&
                oy + Limits.PARZELLE >= range[1] && oy <= range[3]
        }
        val gebaeude = map.buildings.values.toList().filter { b ->
            b.tx + b.w >= range[0] && b.tx <= range[2] && b.ty + b.h >= range[1] && b.ty <= range[3]
        }

        var animiert = false
        inDerWelt(canvas) {
            sichtbareParzellen.forEach { parcel -> drawPicture(canvas, parcelPictures.getOrPut(parcel.id) { recordParcel(map, parcel) }) }
            animiert = MapRenderer.drawWasserGlanz(canvas, deko, range, timeMs)
            animiert = MapRenderer.drawGrenze(canvas, deko, sicht, timeMs, bewegt = !einfach) || animiert

            val entities = ArrayList<Pair<Float, () -> Unit>>()
            sichtbareParzellen.forEach { parcel ->
                parcel.props.forEach { p ->
                    if (FrameGate.propAnimiert(p)) animiert = true
                    val tiefe = if (p.type == PropType.TEPPICH) Float.NEGATIVE_INFINITY else p.tx + p.ty + 0.9f
                    entities.add(tiefe to { PropPainter.draw(canvas, p, parcel.palette, timeMs) })
                }
                parcel.npcIds.mapNotNull { npcProvider(it) }.forEach { npc ->
                    entities.add((npc.tx + npc.ty + 1f) to {
                        CharacterPainter.draw(canvas, npc.look, IsoMath.tileCenterX(npc.tx, npc.ty), IsoMath.tileCenterY(npc.tx, npc.ty), npcHaltung(npc, timeMs))
                    })
                }
            }
            gebaeude.forEach { b ->
                // Tiefe der vorderen Ecke, damit Figuren vor der Fassade sichtbar bleiben
                entities.add((b.tx + b.w - 1 + b.ty + b.h - 1 + 0.95f) to { MapRenderer.drawBuilding(canvas, b) })
            }
            entities.add((px + py) to {
                CharacterPainter.draw(canvas, playerLook, IsoMath.worldX(px, py), IsoMath.worldY(px, py), spielerHaltung(timeMs))
            })
            entities.sortBy { it.first }
            entities.forEach { it.second() }

            if (!einfach) wolkenschatten(canvas, timeMs)
        }

        if (!einfach) stimmung.draussen(canvas, width.toFloat(), height.toFloat(), pal)
        // Der Nebel leuchtet selbst — er liegt über dem Tageslicht, nicht darunter.
        inDerWelt(canvas) {
            animiert = MapRenderer.drawFog(canvas, deko, sicht, if (einfach) 0L else timeMs) || animiert
            drawLichtung(canvas)
        }
        if (!einfach) {
            inDerWelt(canvas) {
                gebaeude.forEach { MapRenderer.drawHausLicht(canvas, it, timeMs) }
                sichtbareParzellen.forEach { parcel ->
                    parcel.props.forEach { p -> Lichtquellen.von(p)?.let { Raumlicht.schein(canvas, it, timeMs, 0.8f) } }
                }
                val nacht = pal == Palette.NACHT || pal == Palette.PURPUR
                Teilchen.schweben(
                    canvas, sicht[0], sicht[1], sicht[2], sicht[3], if (nacht) 22 else 12, timeMs,
                    if (nacht) 0xFFE6FF8A.toInt() else 0xFFFFFAE0.toInt(), if (nacht) 1.9f else 1.3f, blinken = nacht,
                )
            }
            stimmung.rand(canvas, width.toFloat(), height.toFloat(), pal)
        }
        inDerWelt(canvas) {
            animiert = MapRenderer.drawBuildingLabels(canvas, map, range, timeMs, labelScale, bewegt = !einfach) || animiert
        }
        return animiert && !einfach
    }

    /** Träge Wolkenschatten ziehen übers Land. */
    private fun wolkenschatten(canvas: Canvas, timeMs: Long) {
        val drift = timeMs * 0.011f
        val i0 = floor((sicht[0] - drift) / WOLKEN_ABSTAND).toInt() - 1
        val i1 = floor((sicht[2] - drift) / WOLKEN_ABSTAND).toInt() + 1
        val j0 = floor(sicht[1] / (WOLKEN_ABSTAND * 0.6f)).toInt() - 1
        val j1 = floor(sicht[3] / (WOLKEN_ABSTAND * 0.6f)).toInt() + 1
        for (j in j0..j1) for (i in i0..i1) {
            val h = TerrainPainter.hash(i, j)
            if (h % 3 == 0) continue
            val x = (i + (h % 97) / 97f) * WOLKEN_ABSTAND + drift
            val y = (j + (h / 97 % 89) / 89f) * WOLKEN_ABSTAND * 0.6f
            PaintKit.fleck(canvas, x, y, 330f, 130f, 0x2A101C30)
            PaintKit.fleck(canvas, x + 170f, y + 36f, 240f, 100f, 0x26101C30)
        }
    }

    /** Frisch entdecktes Land: Der Nebel darüber weicht nach außen und löst sich auf. */
    private fun drawLichtung(canvas: Canvas) {
        val parcel = gelichtet ?: return
        val t = (System.currentTimeMillis() - gelichtetAb) / LICHTEN_MS.toFloat()
        if (t >= 1f) {
            gelichtet = null
            return
        }
        val m = Limits.PARZELLE / 2f
        val alpha = ((1f - t) * (1f - t) * 215f).toInt()
        for (i in 0 until Limits.PARZELLE step 2) for (k in 0 until Limits.PARZELLE step 2) {
            val u = parcel.originTx() + m + (i + 1 - m) * (1f + 0.5f * t)
            val v = parcel.originTy() + m + (k + 1 - m) * (1f + 0.5f * t)
            PaintKit.fleck(canvas, IsoMath.worldX(u, v), IsoMath.worldY(u, v) - t * 30f, IsoMath.TILE_W * (1.35f + t), IsoMath.TILE_H * (1.5f + t), PaintKit.withAlpha(0xFFBCB8DE.toInt(), alpha))
        }
        postInvalidateOnAnimation()
    }

    /** Nimmt das statische Terrain einer Parzelle in ein Picture auf. */
    private fun recordParcel(map: OutdoorMap, parcel: Parcel): CachedPicture {
        val g = Limits.PARZELLE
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

    /** Nimmt Boden, Türmatten und Wände eines Raums in ein Picture auf. */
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

    private companion object {
        /** Vertikale Ausdehnung der Trefferbox in Kachelhöhen (Sprites sind hoch). */
        const val HIT_HEIGHT = 1.15f

        /** Takt des Ambient-Modus (Schimmern/Wasser) in Millisekunden. */
        const val AMBIENT_MS = 100L

        const val AUFBLENDEN_MS = 420L
        const val TIPP_MS = 420L
        const val LICHTEN_MS = 1800L
        const val UMDREHEN_MS = 2600L
        const val WOLKEN_ABSTAND = 1150f
    }

    private fun stepMovement(dt: Float) {
        val next = path.firstOrNull() ?: return
        val tcx = next.first + 0.5f
        val tcy = next.second + 0.5f
        val dx = tcx - px
        val dy = tcy - py
        val dist = hypot(dx, dy)
        val step = walkSpeed * dt
        val schritteVorher = (walkPhase / PI).toInt()
        walkPhase += dt * 10f
        if ((walkPhase / PI).toInt() != schritteVorher) {
            val (tx, ty) = playerTile()
            listener?.onSchritt(tx, ty)
        }

        // Blickrichtung aus der Bewegungsrichtung in Welt-x ableiten
        val worldDx = IsoMath.worldX(tcx, tcy) - IsoMath.worldX(px, py)
        if (abs(worldDx) > 0.01f) facingRight = worldDx >= 0f
        val worldDy = IsoMath.worldY(tcx, tcy) - IsoMath.worldY(px, py)
        if (abs(worldDy) > 0.01f) vonHinten = worldDy < 0f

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
