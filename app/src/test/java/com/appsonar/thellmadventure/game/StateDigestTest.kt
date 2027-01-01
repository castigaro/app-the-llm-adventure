package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StateDigestTest {

    private fun testSave() = DemoWorld.newSave("Test").also { save ->
        save.world.story = Story(
            title = "Das Echo der Halle",
            premise = "Jemand hat das Licht angelassen.",
            tone = "still",
            secretGoal = SecretGoal(GoalType.BESITZE_ITEM, "i1", paraphrase = "Der Schlüssel"),
        )
    }

    @Test
    fun `digest contains frame, story, area, rooms, inventory and player`() {
        val digest = StateDigest.build(testSave())

        assertTrue(digest.contains("RAHMEN: Requisiten/Farben/Icons nur aus dem Katalog"))
        assertTrue(digest.contains("STORY „Das Echo der Halle“"))
        assertTrue(digest.contains("GEHEIMES ZIEL: besitze_item i1"))
        assertTrue(digest.contains("GEBIET"))
        assertTrue(digest.contains("g1 Sturmwiese (0,0) moos"))
        // The interior behind the building of the current parcel is detailed
        assertTrue(digest.contains("RÄUME:"))
        assertTrue(digest.contains("r1 Stube der Kate 8x6 rost"))
        assertTrue(digest.contains("INVENTAR: leer"))
        assertTrue(digest.contains("SPIELER: draußen in g1 Sturmwiese, Kachel(5,6)"))
    }

    @Test
    fun `parcel line shows buildings with target and undiscovered ones`() {
        val digest = StateDigest.build(testSave())

        // Cottage with a finished interior, tower still undiscovered ("?")
        assertTrue(digest.contains("b1 Alte Kate→r1"))
        assertTrue(digest.contains("b2 Verfallener Turm→?"))
        // The back door of the parlor leads outside, the cellar hatch into the unknown
        assertTrue(digest.contains("S→welt:b1"))
        assertTrue(digest.contains("O→?"))
    }

    @Test
    fun `picked-up item disappears from the room and appears in the inventory`() {
        val save = testSave()
        val crate = save.world.rooms.values.flatMap { it.props }
            .first { it.itemId != null && it.states["verschlossen"] != true }
        val itemId = crate.itemId!!
        val itemName = save.world.items[itemId]!!.name

        val before = StateDigest.build(save)
        assertTrue(before.contains("enthält $itemId"))
        assertTrue(before.contains("INVENTAR: leer"))

        GameEngine.apply(save, listOf(Effect.TakeItem(itemId)))

        val after = StateDigest.build(save)
        assertFalse(after.contains("enthält $itemId"))
        assertTrue(after.contains("INVENTAR: $itemId $itemName"))
        assertTrue(after.contains("aufgenommen"))
    }

    @Test
    fun `facts are capped at the maximum, newest first`() {
        val save = testSave()
        for (i in 1..30) save.world.addFact("Ereignis $i")

        val digest = StateDigest.build(save)
        val factsLine = digest.lines().first { it.startsWith("FAKTEN") }

        assertTrue(factsLine.contains("Ereignis 30"))
        assertFalse(factsLine.contains("Ereignis 5;"))
        // Newest first: "Ereignis 30" comes before "Ereignis 29"
        assertTrue(factsLine.indexOf("Ereignis 30") < factsLine.indexOf("Ereignis 29"))
    }

    @Test
    fun `distant rooms appear by name only`() {
        val save = testSave()
        // A room without a connection to the current parcel stays name-only.
        val far = com.appsonar.thellmadventure.world.Room(
            id = save.world.nextId("r"), name = "Fernes Lager", w = 6, h = 4,
        )
        save.world.addRoom(far)

        val digest = StateDigest.build(save)
        assertTrue(digest.contains("(weitere: ${far.id} Fernes Lager)"))
        assertFalse(digest.contains("${far.id} Fernes Lager 6x4"))
    }

    @Test
    fun `recipes appear including impossible combinations`() {
        val save = testSave()
        save.world.recipes.add(
            com.appsonar.thellmadventure.world.Recipe("c1", listOf("i1", "i2"), "i9")
        )
        save.world.recipes.add(
            com.appsonar.thellmadventure.world.Recipe("c2", listOf("i1", "i3"), null)
        )

        val digest = StateDigest.build(save)
        assertTrue(digest.contains("c1 i1+i2→i9"))
        assertTrue(digest.contains("c2 i1+i3→unmöglich"))
    }
}
