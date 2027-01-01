package com.appsonar.thellmadventure.data

import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Palette
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric provides the real org.json implementation for JVM tests.
@RunWith(RobolectricTestRunner::class)
class GameSaveTest {

    @Test
    fun `save game survives a JSON round trip without loss`() {
        val original = DemoWorld.newSave("Testwelt")
        original.world.story = Story(
            title = "Das Echo der Halle",
            premise = "Jemand hat das Licht angelassen.",
            tone = "melancholisch",
            secretGoal = SecretGoal(GoalType.BESITZE_ITEM, "i1", paraphrase = "Der Schlüssel."),
            baseStory = "mondstation",
        )
        original.historyFor("n1").add(DialogMessage(DialogMessage.ROLE_NPC, "Hallo."))

        val loaded = GameSave.fromJson(original.toJson())

        assertEquals(original.id, loaded.id)
        assertEquals("Testwelt", loaded.name)
        assertEquals(original.roomId, loaded.roomId)
        assertEquals(GameSave.VERSION, loaded.version)
        assertEquals(original.ptx to original.pty, loaded.ptx to loaded.pty)
        assertEquals(original.world.rooms.keys, loaded.world.rooms.keys)
        assertEquals(original.world.items.keys, loaded.world.items.keys)
        assertEquals(original.world.facts, loaded.world.facts)
        assertEquals("Das Echo der Halle", loaded.world.story?.title)
        assertEquals(GoalType.BESITZE_ITEM, loaded.world.story?.secretGoal?.type)
        assertEquals(1, loaded.historyFor("n1").size)

        // Outdoor map: parcels, terrain and buildings survive the round trip
        val outdoor = loaded.world.outdoor!!
        assertEquals(original.world.outdoor!!.parcels.keys, outdoor.parcels.keys)
        assertEquals(original.world.outdoor!!.buildings.keys, outdoor.buildings.keys)
        val parcel = outdoor.parcels.values.first()
        val originalParcel = original.world.outdoor!!.parcels.values.first()
        assertTrue(parcel.terrain.contentEquals(originalParcel.terrain))
        assertEquals(originalParcel.props.size, parcel.props.size)

        val roomId = original.world.rooms.keys.first()
        val room = loaded.world.room(roomId)!!
        val originalRoom = original.world.room(roomId)!!
        assertEquals(originalRoom.props.size, room.props.size)
        assertEquals(originalRoom.doors.size, room.doors.size)
        assertEquals(Palette.ROST, room.palette)
        // States and item references are kept (the chest is outdoors)
        val chest = parcel.props.first { it.states["offen"] == true }
        assertNotNull(chest.itemId)
    }

    @Test
    fun `the plot is saved with the game`() {
        val save = DemoWorld.newSave("Testwelt")
        save.world.plot = PlotFixtures.plot().also {
            it.progress.stageIndex = 1
            it.progress.learned.add("W1")
            it.progress.sources["W1"] = "Alte Fischerin"
            it.bindings["G1"] = "i1"
        }
        save.dialogCache["n1|1|hallo"] = CachedTurn("Sei gegrüßt.", listOf("Hallo.", "Tschüss."), listOf("W1"))

        val loaded = GameSave.fromJson(save.toJson())
        val plot = loaded.world.plot!!

        assertEquals(4, plot.stages.size)
        assertEquals(1, plot.progress.stageIndex)
        assertTrue("W1" in plot.progress.learned)
        assertEquals("i1", plot.bindings["G1"])
        assertEquals("Alte Fischerin", plot.progress.sources["W1"])
        val cached = loaded.dialogCache["n1|1|hallo"]!!
        assertEquals("Sei gegrüßt." to listOf("Hallo.", "Tschüss."), cached.say to cached.options)
        assertEquals(listOf("W1"), cached.knowledge)
        // A clone carries the plot too.
        assertEquals(1, save.cloneAs("Kopie").world.plot?.progress?.stageIndex)
    }

    @Test
    fun `saves from before the plot are the old format`() {
        assertEquals(4, GameSave.VERSION)
        val json = DemoWorld.newSave("Vor dem Faden").toJson().put("version", 2)

        val loaded = GameSave.fromJson(json)

        assertTrue(loaded.version < GameSave.VERSION)
        assertNull(loaded.world.plot)
        assertEquals(GameSave.VERSION, DemoWorld.newSave("Neu").version)
    }

    @Test
    fun `missing version means the old format`() {
        val json = DemoWorld.newSave("Alt").toJson()
        json.remove("version")
        val loaded = GameSave.fromJson(json)
        assertEquals(1, loaded.version)
        assertTrue(loaded.version < GameSave.VERSION)
    }

    @Test
    fun `unknown enum names are dropped tolerantly`() {
        val save = DemoWorld.newSave("Testwelt")
        val json = save.toJson()
        val room = json.getJSONObject("world").getJSONArray("rooms").getJSONObject(0)
        // Break the palette → default; break a prop type → the prop is dropped
        room.put("palette", "NEON_PINK")
        val props = room.getJSONArray("props")
        val propCount = props.length()
        props.getJSONObject(0).put("type", "WARPKERN")

        val loaded = GameSave.fromJson(json)
        val loadedRoom = loaded.world.rooms.values.first()

        assertEquals(Palette.STAHL, loadedRoom.palette)
        assertEquals(propCount - 1, loadedRoom.props.size)
    }

    @Test
    fun `ID counters stay unique after loading`() {
        val save = DemoWorld.newSave("Testwelt")
        val before = save.world.items.keys.toSet()
        val loaded = GameSave.fromJson(save.toJson())
        val newId = loaded.world.nextId("i")
        assertTrue("$newId darf nicht kollidieren", newId !in before)
    }

    @Test
    fun `cloneAs creates a deep copy with a new id`() {
        val save = DemoWorld.newSave("Testwelt")
        val clone = save.cloneAs("Sicherung")
        assertTrue(clone.id != save.id)
        assertEquals("Sicherung", clone.name)
        assertEquals(save.version, clone.version)
        // Depth: a change to the clone does not touch the original
        val roomId = save.world.rooms.keys.first()
        clone.world.room(roomId)!!.props.removeAt(0)
        assertTrue(
            clone.world.room(roomId)!!.props.size <
                save.world.room(roomId)!!.props.size
        )
    }

    @Test
    fun `story without a secret goal is discarded`() {
        val json = JSONObject().apply {
            put("titel", "Kaputt")
            put("praemisse", "…")
        }
        assertNull(Story.fromJson(json))
    }
}
