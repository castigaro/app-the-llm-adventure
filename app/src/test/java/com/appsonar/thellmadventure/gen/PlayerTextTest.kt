package com.appsonar.thellmadventure.gen

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTextTest {

    @Test
    fun `lone world IDs are removed`() {
        assertEquals("Zum Wärterhaus gehen und versuchen einzutreten", PlayerText.withoutIds("Zum Wärterhaus b9 gehen und versuchen einzutreten"))
        assertEquals("Den Feuerwärter nach dem Amulett fragen", PlayerText.withoutIds("Den Feuerwärter n6 nach dem Amulett fragen"))
        assertEquals("Das Sicherungsseil genauer untersuchen", PlayerText.withoutIds("Das Sicherungsseil p62 genauer untersuchen"))
        assertEquals("Frag den Wirt, bevor es dunkel wird.", PlayerText.withoutIds("Frag den Wirt n3, bevor es dunkel wird."))
    }

    @Test
    fun `IDs in parentheses are removed with the parentheses`() {
        assertEquals("Frag den Wirt danach.", PlayerText.withoutIds("Frag den Wirt (n3) danach."))
        assertEquals("Seil und Haken verbinden", PlayerText.withoutIds("Seil und Haken (p2, i4) verbinden"))
    }

    @Test
    fun `text without world IDs stays unchanged`() {
        listOf(
            "Der Zug nach B9 fährt gleich.",
            "Sektor x7 ist gesperrt.",
            "Vitamin-b12 hilft nicht.",
            "Kabine n6b bleibt zu.",
            "Zimmer 9 im 2. Stock.",
        ).forEach { assertEquals(it, PlayerText.withoutIds(it)) }
    }

    @Test
    fun `a text of only an ID becomes empty`() {
        assertEquals("", PlayerText.withoutIds("n6"))
    }
}
