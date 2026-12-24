package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoteExcerptTest {
    private fun excerpt(text: String, title: String = "otra-cosa") = NoteExcerpt.of(text, title)

    @Test
    fun `sin frontmatter ni marcas de markdown`() {
        val note = """
            ---
            tags: [trabajo]
            ---

            ## Plan
            Hablar con **Ana** de *la mudanza* y ver [[proyectos/casa|la casa]] en [el mapa](https://ejemplo.org).
        """.trimIndent()
        assertEquals("Plan Hablar con Ana de la mudanza y ver la casa en el mapa.", excerpt(note))
    }

    @Test
    fun `los elementos de una lista se separan`() {
        assertEquals("Súper: leche · pan · huevos Y ya", excerpt("Súper:\n- [ ] leche\n- [x] pan\n- huevos\n\nY ya"))
    }

    @Test
    fun `citas, rayas, comentarios y tablas`() {
        assertEquals("Una cita sigue", excerpt("> Una cita\n\n---\n%% oculto %%\nsigue"))
        assertEquals("País Capital Perú Lima", excerpt("| País | Capital |\n|---|:---:|\n| Perú | Lima |"))
    }

    @Test
    fun `una raya después del frontmatter no abre otro`() {
        assertEquals("uno dos", excerpt("---\ntags: a\n---\n---\nuno\n\n---\ndos"))
    }

    @Test
    fun `nota vacía o solo con frontmatter`() {
        assertEquals("", excerpt(""))
        assertEquals("", excerpt("\n  \n"))
        assertEquals("", excerpt("---\ntags: [a]\n---\n"))
    }

    @Test
    fun `la primera línea no repite el título`() {
        assertEquals("Con Ana y Luis", excerpt("# ¡Reunión del lunes!\nCon Ana y Luis", "reunión-del-lunes"))
        assertEquals("", excerpt("Reunión del lunes\n", "reunión-del-lunes"))
        // Si dice algo más que el título, se queda.
        assertEquals("Reunión del lunes 14", excerpt("Reunión del lunes 14", "reunión-del-lunes"))
        assertEquals("🚀", excerpt("🚀", "🎉"))
    }

    @Test
    fun `el título en NFD es el mismo`() {
        assertEquals("sigue", excerpt("Canción\nsigue", "cancio\u0301n"))
    }

    @Test
    fun `acentos y emoji se quedan, sin partir ninguno al cortar`() {
        assertEquals("Ñandú 🎉 café", excerpt("Ñandú 🎉 café"))
        for (pad in 0..3) {
            val cut = excerpt("a".repeat(pad) + "🎉".repeat(500))
            assertTrue(cut.endsWith("🎉…"), cut)
            assertTrue(cut.length <= NoteExcerpt.MAX_CHARS + 1)
        }
    }

    @Test
    fun `lo largo se corta entre palabras`() {
        val cut = excerpt("palabra ".repeat(1000))
        assertTrue(cut.endsWith("palabra…"), cut)
        assertTrue(cut.length <= NoteExcerpt.MAX_CHARS + 1)
        assertFalse(cut.contains("  "))
    }
}
