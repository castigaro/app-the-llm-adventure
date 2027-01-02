package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.gen.PlanTags
import com.appsonar.thellmadventure.gen.Placement
import com.appsonar.thellmadventure.gen.Slot
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import com.appsonar.thellmadventure.world.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The binding scheduler: what the next place realises, and what the engine places itself. */
class PlotPlacerTest {

    private class Scene(val save: GameSave, val goal: Item, val room: Room)

    /** One room, the fixture plot, the goal hidden and the flint carried from the start. */
    private fun scene(): Scene {
        val world = WorldState()
        val room = Room(world.nextId("r"), "Hütte", 8, 6).also { it.doors.add(Door(Wall.N, 3)) }
        world.addRoom(room)
        val goal = Item(world.nextId("i"), "Leuchtstein", holder = Item.HOLDER_HIDDEN).also(world::addItem)
        val flint = Item(world.nextId("i"), "Feuerstein", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        world.plot = PlotFixtures.plot().also {
            it.bindings["G1"] = goal.id
            it.bindings["G4"] = flint.id
        }
        return Scene(GameSave(name = "T", world = world, roomId = room.id), goal, room)
    }

    private fun fillPlaces(world: WorldState, count: Int) {
        while (world.placeCount() < count) world.addRoom(Room(world.nextId("r"), "Füllraum", 6, 4))
    }

    private fun emptyRoom(world: WorldState): Room = Room(world.nextId("r"), "Neu", 8, 6).also {
        it.doors.add(Door(Wall.S, 3, targetRoomId = "r1"))
        world.addRoom(it)
    }

    @Test
    fun `the current stage comes first and is forced`() {
        val scene = scene()

        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM)

        assertEquals("G2", placements.first().planId)
        assertEquals(Slot.ITEM, placements.first().slot)
        assertTrue(placements.first().forced)
        assertTrue(placements.size <= PlotPlacer.MAX_PER_PLACE)
        // Later stages are asked for unforced; the goal's door and fire wait for the last stage.
        assertEquals(listOf("G2", "F1", "G3"), placements.map { it.planId })
        assertTrue(placements.drop(1).none { it.forced })
    }

    @Test
    fun `a minimal plot cannot collapse into the first place`() {
        val world = WorldState()
        world.addRoom(Room(world.nextId("r"), "Start", 8, 6))
        val goal = Item(world.nextId("i"), "Kernschlüssel", holder = Item.HOLDER_HIDDEN).also(world::addItem)
        val plot = MinimalPlot.build("Kernschlüssel").also { it.bindings["G1"] = goal.id }
        world.plot = plot
        val save = GameSave(name = "T", world = world)

        val first = PlotPlacer.nextBindings(save, PlotPlacer.PlaceKind.ROOM).map { it.planId }
        assertEquals(listOf("G2"), first)

        // At the last stage the note and the key are found; now the lock with the goal is forced.
        listOf("G2", "G3").forEach { id ->
            plot.bindings[id] = Item(world.nextId("i"), id, holder = Item.HOLDER_INVENTORY).also(world::addItem).id
        }
        plot.progress.stageIndex = 2
        val last = PlotPlacer.nextBindings(save, PlotPlacer.PlaceKind.ROOM)
        assertTrue(last.single { it.planId == "L1" }.forced)
        assertTrue(last.none { it.planId == "G3" || it.planId == "G1" })
    }

    @Test
    fun `once all stages are done the way to the finale is forced`() {
        val scene = scene()
        scene.save.world.plot!!.progress.stageIndex = 4

        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM)

        assertTrue(placements.single { it.planId == "L1" }.forced)
        assertTrue(placements.single { it.planId == "X1" }.forced)
    }

    @Test
    fun `the way to the finale is forced before the place limit`() {
        val scene = scene()
        fillPlaces(scene.save.world, Limits.MAX_PLACES - 4)

        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.PARCEL)

        assertTrue(placements.filter { it.planId in setOf("L1", "X1") }.all { it.forced })
        assertEquals(setOf("G2", "L1", "X1"), placements.map { it.planId }.toSet())
    }

    @Test
    fun `secrets are scheduled but never forced`() {
        val scene = scene()
        val plot = scene.save.world.plot!!
        listOf("G2", "G3", "F1", "X1", "L1").forEach { plot.bindings[it] = "bound-$it" }
        fillPlaces(scene.save.world, Limits.MAX_PLACES)

        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM)

        val secret = placements.single { it.planId == "L2" }
        assertEquals(Slot.CONTAINER_LOCK, secret.slot)
        assertFalse(secret.forced)
    }

    @Test
    fun `one place gets at most one entrance lock, figure and plot place`() {
        val scene = scene()
        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM)

        listOf(Slot.ENTRANCE_LOCK, Slot.FIGURE, Slot.PLACE).forEach { slot ->
            assertTrue(placements.count { it.slot == slot } <= 1)
        }
    }

    @Test
    fun `the engine places a forced item the AI skipped`() {
        val scene = scene()
        val world = scene.save.world
        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM)
        val room = emptyRoom(world)

        PlotPlacer.settle(scene.save, PlotPlacer.Place.InRoom(room), PlotPlacer.tags(scene.save, placements))

        val lantern = world.items[world.plot!!.bindings["G2"]]!!
        assertEquals("Leere Laterne", lantern.name)
        val chest = room.props.single { it.itemId == lantern.id }
        assertEquals(Item.holderProp(chest.id), lantern.holder)
        // Requested, but not forced: left to a later place.
        assertNull(world.plot!!.bindings["L1"])
    }

    @Test
    fun `a forced goal behind an opened lock is the hidden goal item itself`() {
        val scene = scene()
        val world = scene.save.world
        val plot = world.plot!!
        val door = scene.room.doors.single()
        plot.bindings["L1"] = world.doorKey(scene.room.id, door)
        plot.progress.opened.add("L1")

        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM, world.doorKey(scene.room.id, door))
        assertEquals("G1", placements.first().planId)
        assertTrue(placements.first().forced)

        val behind = emptyRoom(world)
        PlotPlacer.settle(scene.save, PlotPlacer.Place.InRoom(behind), PlotPlacer.tags(scene.save, placements))

        assertTrue(behind.props.any { it.itemId == scene.goal.id })
        assertEquals(1, world.items.values.count { it.name == "Leuchtstein" })
    }

    @Test
    fun `a forced entrance lock locks a free door or adds one`() {
        val scene = scene()
        val world = scene.save.world
        val room = emptyRoom(world)
        val lock = Placement("L1", "Tür des Leuchtturms", "", Slot.ENTRANCE_LOCK, forced = true)

        PlotPlacer.settle(scene.save, PlotPlacer.Place.InRoom(room), PlanTags(listOf(lock)))

        val door = room.doors.single { it.locked }
        assertEquals("Tür des Leuchtturms", door.label)
        assertEquals(world.doorKey(room.id, door), world.plot!!.bindings["L1"])
        assertNull(door.targetRoomId)
        // The way back stays open.
        assertFalse(room.doors.single { it.targetRoomId == "r1" }.locked)
    }

    @Test
    fun `a forced building lock locks an empty building or builds a hut`() {
        val scene = scene()
        val world = scene.save.world
        world.outdoor = OutdoorMap()
        val parcel = Parcel(world.nextId("g"), 1, 0, "Wiese").also { world.outdoor!!.addParcel(it) }
        val lock = Placement("L1", "Der Leuchtturm", "", Slot.ENTRANCE_LOCK, forced = true)

        PlotPlacer.settle(scene.save, PlotPlacer.Place.InParcel(parcel), PlanTags(listOf(lock)))

        val building = world.outdoor!!.buildings[world.plot!!.bindings["L1"]]!!
        assertTrue(building.locked)
        assertEquals("Der Leuchtturm", building.name)
        assertTrue(building.id in parcel.buildingIds)
        assertTrue(world.outdoor!!.walkable(building.doorTile().first, building.doorTile().second))
    }

    @Test
    fun `forced figure, object and container lock are created by the engine`() {
        val scene = scene()
        val world = scene.save.world
        val room = emptyRoom(world)
        val tags = PlanTags(listOf(
            Placement("F1", "Alte Fischerin", "Sie hat den Turm noch brennen sehen und erzählt gern davon.", Slot.FIGURE, true),
            Placement("X1", "Leuchtfeuer", "", Slot.OBJECT, true),
            Placement("L2", "Versiegelte Flasche", "", Slot.CONTAINER_LOCK, true),
        ))

        PlotPlacer.settle(scene.save, PlotPlacer.Place.InRoom(room), tags)

        val plot = world.plot!!
        val fisher = world.npcs[plot.bindings["F1"]]!!
        assertEquals(room.id, fisher.roomId)
        assertTrue(fisher.id in room.npcIds)
        assertTrue(fisher.characterCard.length >= 20)
        val fire = room.props.single { it.id == plot.bindings["X1"] }
        assertEquals("Leuchtfeuer", fire.name)
        assertFalse(fire.blocksTile)
        val bottle = room.props.single { it.id == plot.bindings["L2"] }
        assertEquals(true, bottle.states["verschlossen"])
        assertNull(bottle.itemId)
    }

    @Test
    fun `a forced place is the generated parcel itself`() {
        val scene = scene()
        val world = scene.save.world
        world.plot!!.progress.revealed.add("O1")
        val placements = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.PARCEL)
        assertNotNull(placements.singleOrNull { it.planId == "O1" && it.slot == Slot.PLACE })

        world.outdoor = OutdoorMap()
        val parcel = Parcel(world.nextId("g"), 1, 0, "Wiese").also { world.outdoor!!.addParcel(it) }
        val tags = PlanTags(listOf(Placement("O1", "Turmkammer", "", Slot.PLACE, true)))
        PlotPlacer.settle(scene.save, PlotPlacer.Place.InParcel(parcel), tags)

        assertEquals(parcel.id, world.plot!!.bindings["O1"])
        assertEquals("Turmkammer", parcel.name)
    }

    @Test
    fun `a plot place is never offered to a room`() {
        val scene = scene()
        val world = scene.save.world
        world.plot!!.progress.revealed.add("O1")

        assertTrue(PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM).none { it.slot == Slot.PLACE })
        // Not even as the content behind an opened entrance: the room behind stays a room.
        val fixture = world.plot!!
        val plot = Plot(
            fixture.elements,
            fixture.locks.map { if (it.id == "L1") Lock(it.id, it.kind, it.name, it.opener, listOf("O1")) else it },
            fixture.recipes, fixture.stages, fixture.secrets, fixture.finale, fixture.start,
            fixture.progress, fixture.bindings,
        )
        world.plot = plot
        val door = scene.room.doors.single()
        plot.bindings["L1"] = world.doorKey(scene.room.id, door)
        plot.progress.opened.add("L1")
        val behind = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM, scene.save.world.doorKey(scene.room.id, door))
        assertTrue(behind.none { it.planId == "O1" })
    }

    @Test
    fun `no entrance lock is asked of a room without budget for a room behind`() {
        val scene = scene()
        scene.save.world.plot!!.progress.stageIndex = 4

        val open = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM, newDoorsAllowed = 1)
        assertTrue(open.any { it.planId == "L1" && it.slot == Slot.ENTRANCE_LOCK })
        val full = PlotPlacer.nextBindings(scene.save, PlotPlacer.PlaceKind.ROOM, newDoorsAllowed = 0)
        assertTrue(full.none { it.slot == Slot.ENTRANCE_LOCK })
        assertTrue("the finale's fire still comes", full.any { it.planId == "X1" })
    }

    @Test
    fun `a figure never stands in front of a plot object`() {
        val scene = scene()
        val world = scene.save.world
        val room = emptyRoom(world)
        val fire = Prop(world.nextId("p"), PropType.KAMIN, 3, 2, name = "Leuchtfeuer").also(room.props::add)
        world.plot!!.bindings["X1"] = fire.id
        // The AI put a figure straight in front of the fire.
        val guard = Npc(world.nextId("n"), "Wächter", roomId = room.id, tx = 4, ty = 3).also {
            world.addNpc(it)
            room.npcIds.add(it.id)
        }

        PlotPlacer.settle(scene.save, PlotPlacer.Place.InRoom(room), PlanTags(listOf(
            Placement("F1", "Alte Fischerin", "Sie hat den Turm noch brennen sehen und erzählt gern davon.", Slot.FIGURE, true),
        )))

        val covering = PlotPlacer.coveringTiles(fire.tx, fire.ty)
        assertEquals(setOf(4 to 3, 4 to 2, 3 to 3), covering)
        val fisher = world.npcs[world.plot!!.bindings["F1"]]!!
        listOf(guard, fisher).forEach { npc ->
            assertFalse("${npc.name} hides the fire", (npc.tx to npc.ty) in covering)
            assertTrue(room.walkable(npc.tx, npc.ty))
        }
        assertFalse(guard.tx == fisher.tx && guard.ty == fisher.ty)
    }

    @Test
    fun `nothing is scheduled without a plot`() {
        val save = GameSave(name = "Alt", world = WorldState())
        assertTrue(PlotPlacer.nextBindings(save, PlotPlacer.PlaceKind.ROOM).isEmpty())
    }
}
