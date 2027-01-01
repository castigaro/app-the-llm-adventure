package com.appsonar.thellmadventure.world

import com.appsonar.thellmadventure.data.GameSave

/**
 * Hardcoded demo outdoor world: two parcels (seam with a path), one building
 * with a finished interior and a second one with an undiscovered interior.
 * Serves as an offline playground for renderer, seams, fog edges, entering
 * and leaving buildings and persistence – the real worlds are created by the AI.
 */
object DemoWorld {

    fun newSave(name: String): GameSave {
        val world = WorldState()
        val outdoor = OutdoorMap()
        world.outdoor = outdoor
        val g = Limits.PARCEL

        // Parcel g1 (0,0): meadow with a path to the east and a small pond.
        val g1 = Parcel(
            id = world.nextId("g"),
            gx = 0,
            gy = 0,
            name = "Sturmwiese",
            palette = Palette.MOOS,
        )
        val linesG1 = listOf(
            "gggggggggggg",
            "ggggggbbgggg",
            "ggg~~ggggggg",
            "gg~~~ggggggg",
            "ggg~~ggggegg",
            "ggggggwwwwww",
            "gggwwwwggggg",
            "gggggggggggg",
            "ggbbggggggse",
            "gggggggggsse",
            "gggggggggggg",
            "gggggggggggg",
        )
        linesG1.forEachIndexed { ly, line ->
            line.forEachIndexed { lx, symbol ->
                g1.setTerrainLocal(lx, ly, Terrain.fromSymbol(symbol) ?: Terrain.GRAS)
            }
        }
        outdoor.addParcel(g1)

        // Parcel g2 (1,0): shore area – the path continues across the seam.
        val g2 = Parcel(
            id = world.nextId("g"),
            gx = 1,
            gy = 0,
            name = "Uferpfad",
            palette = Palette.SAND,
        )
        val linesG2 = listOf(
            "gggggss~~~~~",
            "ggggsss~~~~~",
            "gggggss~~~~~",
            "ggggggss~~~~",
            "ggggggss~~~~",
            "wwwggggss~~~",
            "gggwwwggss~~",
            "gggggwwggs~~",
            "ggggggggss~~",
            "gggggggss~~~",
            "ggggggss~~~~",
            "gggggss~~~~~",
        )
        linesG2.forEachIndexed { ly, line ->
            line.forEachIndexed { lx, symbol ->
                g2.setTerrainLocal(lx, ly, Terrain.fromSymbol(symbol) ?: Terrain.GRAS)
            }
        }
        outdoor.addParcel(g2)

        // Interior of the cottage (fully generated – the back door leads outside).
        val r1 = Room(
            id = world.nextId("r"),
            name = "Stube der Kate",
            w = 8,
            h = 6,
            palette = Palette.ROST,
        )

        // Buildings: inhabited cottage (interior finished) + ruined tower ("?").
        val cottage = Building(
            id = world.nextId("b"),
            name = "Alte Kate",
            tx = 2,
            ty = 7,
            w = 2,
            h = 2,
            style = BuildingStyle.HUETTE,
            colorSlot = 6,
            targetRoomId = r1.id,
        )
        outdoor.buildings[cottage.id] = cottage
        g1.buildingIds.add(cottage.id)

        val tower = Building(
            id = world.nextId("b"),
            name = "Verfallener Turm",
            tx = g + 2,
            ty = 2,
            w = 2,
            h = 2,
            style = BuildingStyle.TURM,
            colorSlot = 7,
            targetRoomId = null,
        )
        outdoor.buildings[tower.id] = tower
        g2.buildingIds.add(tower.id)

        r1.doors.add(Door(Wall.S, 4, targetRoomId = "welt:${cottage.id}", label = "Nach draußen"))
        r1.doors.add(Door(Wall.O, 2, targetRoomId = null, label = "Kellerluke"))

        // Items: lie in props, disappear when picked up.
        val i1 = Item(
            world.nextId("i"), "Alter Schlüssel", "Kalt, schwer, dreizackiger Bart.",
            IconSpec(colorIdx = 3, motif = IconArchetype.SCHLUESSEL, material = IconMaterial.MESSING, worn = true),
        )
        val i2 = Item(
            world.nextId("i"), "Brecheisen", "Gutes, ehrliches Werkzeug.",
            IconSpec(colorIdx = 7, motif = IconArchetype.WERKZEUG, material = IconMaterial.EISEN),
        )
        val i3 = Item(
            world.nextId("i"), "Ölkanne", "Halb voll. Oder halb leer.",
            IconSpec(colorIdx = 6, motif = IconArchetype.KRUG, material = IconMaterial.EISEN),
        )

        // Props outdoors (global tiles!)
        val chest = Prop(world.nextId("p"), PropType.TRUHE, 6, 2, "Vergrabene Truhe", colorSlot = 6, states = mutableMapOf("verschlossen" to true), itemId = i1.id)
        g1.props.addAll(
            listOf(
                chest,
                Prop(world.nextId("p"), PropType.STEIN, 9, 3, "Bemooster Findling", colorSlot = 7),
                Prop(world.nextId("p"), PropType.PFLANZE, 1, 4, "Windzerzauster Busch", colorSlot = 2),
                Prop(world.nextId("p"), PropType.BRUNNEN, 8, 8, "Alter Ziehbrunnen", colorSlot = 5),
            )
        )
        val barrel = Prop(world.nextId("p"), PropType.FASS, g + 1, 8, "Angespültes Fass", colorSlot = 6, itemId = i3.id)
        g2.props.addAll(
            listOf(
                barrel,
                Prop(world.nextId("p"), PropType.ANKER, g + 6, 9, "Rostiger Anker", colorSlot = 7),
            )
        )

        // Props in the parlor (local room tiles)
        val crate = Prop(world.nextId("p"), PropType.KISTE, 2, 2, "Sperrholzkiste", colorSlot = 6, itemId = i2.id)
        r1.props.addAll(
            listOf(
                crate,
                Prop(world.nextId("p"), PropType.BETT, 6, 1, "Durchgelegenes Bett", colorSlot = 4),
                Prop(world.nextId("p"), PropType.OFEN, 1, 1, "Kalter Ofen", colorSlot = 7),
                Prop(world.nextId("p"), PropType.TEPPICH, 4, 3, "Abgetretener Läufer", colorSlot = 4, blocksTile = false),
            )
        )

        // A figure outdoors at the seam – dialog playground.
        val npc = Npc(
            id = world.nextId("n"),
            name = "Fährfrau Ottil",
            roomId = g2.id,
            tx = g + 4,
            ty = 7,
            look = Look(BodyShape.ROBE, colorA = 5, colorB = 3, headgear = Headgear.KAPUZE),
            characterCard = "Wortkarg, kennt jede Sandbank. Wartet seit Jahren auf ein bestimmtes Boot.",
            role = "Fährfrau",
        )
        world.addNpc(npc)
        g2.npcIds.add(npc.id)

        // Back references of the items to their props
        i1.holder = Item.holderProp(chest.id)
        i2.holder = Item.holderProp(crate.id)
        i3.holder = Item.holderProp(barrel.id)

        world.addRoom(r1)
        world.addItem(i1)
        world.addItem(i2)
        world.addItem(i3)
        world.addFact("Spiel gestartet auf ${g1.id} ${g1.name}")

        return GameSave(
            name = name,
            world = world,
            roomId = GameSave.PLACE_OUTDOORS,
            ptx = 5,
            pty = 6,
            playerLook = Look(BodyShape.TRAPEZ, colorA = 0, colorB = 3, headgear = Headgear.HUT),
        )
    }
}
