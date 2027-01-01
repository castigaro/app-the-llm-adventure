package com.appsonar.thellmadventure.world

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric because of org.json – in the unit-test android.jar it is only stubbed.
@RunWith(RobolectricTestRunner::class)
class IconSpecTest {

    @Test
    fun `JSON round trip keeps all new fields`() {
        val spec = IconSpec(
            colorIdx = 4,
            motif = IconArchetype.LATERNE,
            material = IconMaterial.MESSING,
            glows = true,
            worn = true,
        )
        val loaded = IconSpec.fromJson(spec.toJson())
        assertEquals(IconArchetype.LATERNE, loaded.motif)
        assertEquals(IconMaterial.MESSING, loaded.material)
        assertEquals(4, loaded.colorIdx)
        assertTrue(loaded.glows)
        assertTrue(loaded.worn)
    }

    @Test
    fun `legacy JSON without motif parses and yields a sensible motif`() {
        // Save from the time before the detail icons: only shape/colorIdx/glyph.
        val old = JSONObject().put("shape", "SCHLUESSEL").put("colorIdx", 3).put("glyph", "K")
        val spec = IconSpec.fromJson(old)
        assertNull(spec.motif)
        assertFalse(spec.glows)
        // The legacy shape decides when the name yields nothing either
        val (motif, material) = spec.motifAndMaterial("Xyzzy")
        assertEquals(IconArchetype.SCHLUESSEL, motif)
        assertEquals(IconMaterial.MESSING, material)
    }

    @Test
    fun `name keyword beats the legacy shape`() {
        val old = IconSpec(shape = IconShape.KREIS)
        val (motif, material) = old.motifAndMaterial("Rostiger Schlüssel")
        assertEquals(IconArchetype.SCHLUESSEL, motif)
        assertEquals(IconMaterial.MESSING, material)
    }

    @Test
    fun `explicit motif beats derivation from the name`() {
        val spec = IconSpec(motif = IconArchetype.MUENZE, material = IconMaterial.STEIN)
        val (motif, material) = spec.motifAndMaterial("Rostiger Schlüssel")
        assertEquals(IconArchetype.MUENZE, motif)
        assertEquals(IconMaterial.STEIN, material)
    }

    @Test
    fun `derivation recognizes the specific before the general`() {
        // "Schraubenschlüssel" is a tool, not a key
        assertEquals(IconArchetype.WERKZEUG, IconSpec.derived("Schraubenschlüssel").motif)
        // "Edelstein" is a crystal, not a stone
        assertEquals(IconArchetype.KRISTALL, IconSpec.derived("Edelstein").motif)
        // "Zahnrad" is not a bone
        assertEquals(IconArchetype.ZAHNRAD, IconSpec.derived("Messing-Zahnrad").motif)
    }

    @Test
    fun `glowing motifs are flagged during derivation`() {
        assertTrue(IconSpec.derived("Alte Fackel").glows)
        assertTrue(IconSpec.derived("Sturmlaterne").glows)
        assertFalse(IconSpec.derived("Holzeimer").glows)
    }

    @Test
    fun `hash fallback is deterministic and always valid`() {
        val a = IconSpec.derived("Xyzzy-Artefakt")
        val b = IconSpec.derived("Xyzzy-Artefakt")
        assertEquals(a.motif, b.motif)
        assertEquals(a.material, b.material)
        assertEquals(a.colorIdx, b.colorIdx)
        assertTrue(a.colorIdx in SLOT_COLORS.indices)
    }
}
