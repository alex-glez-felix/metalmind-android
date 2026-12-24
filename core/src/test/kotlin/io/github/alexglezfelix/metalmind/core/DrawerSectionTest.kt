package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

class DrawerSectionTest {
    @Test
    fun `desplegadas mientras no se plieguen`() {
        assertEquals(emptySet(), DrawerSection.closed(null))
        assertEquals(emptySet(), DrawerSection.closed(setOf("otra")))
    }

    @Test
    fun `cada combinación se recuerda igual`() {
        for (closed in listOf(emptySet(), setOf(DrawerSection.Folders), setOf(DrawerSection.Tags), DrawerSection.entries.toSet())) {
            assertEquals(closed, DrawerSection.closed(DrawerSection.keys(closed)))
        }
        // Lo que ya está guardado en los teléfonos.
        assertEquals(setOf("carpetas", "tags", "plantillas"), DrawerSection.keys(DrawerSection.entries.toSet()))
    }
}
