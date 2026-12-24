package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PinnedNotesTest {
    private class MemoryStore(var saved: String? = null) : PinStore {
        override fun load() = saved

        override fun save(pins: String) {
            saved = pins
        }
    }

    @Test
    fun `fijar y quitar, la última primero`() {
        val pins = PinnedNotes(MemoryStore())
        pins.toggle("a.md")
        pins.toggle("proyectos/b.md")
        assertEquals(listOf("proyectos/b.md", "a.md"), pins.paths.value)
        pins.toggle("a.md")
        assertEquals(listOf("proyectos/b.md"), pins.paths.value)
    }

    @Test
    fun `sobreviven al proceso`() {
        val store = MemoryStore()
        PinnedNotes(store).apply {
            toggle("Año nuevo, ideas.md")
            toggle("🎉/fiesta.md")
        }
        assertEquals(listOf("🎉/fiesta.md", "Año nuevo, ideas.md"), PinnedNotes(store).paths.value)
    }

    @Test
    fun `sin ninguna queda vacío, no una ruta vacía`() {
        val store = MemoryStore()
        PinnedNotes(store).apply {
            toggle("a.md")
            toggle("a.md")
        }
        assertEquals(emptyList(), PinnedNotes(store).paths.value)
    }
}
