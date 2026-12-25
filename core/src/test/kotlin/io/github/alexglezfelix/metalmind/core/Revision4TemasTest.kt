package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Revisión de #35 y #38: lo que el escritorio (serde-saphyr 2.0.0) acepta o rechaza, y aquí no. */
class Revision4TemasTest {
    private val base = "extends: metalmind-oscuro\n"

    private fun load(text: String) = Themes(mapOf("a" to text)).load("a")

    private fun loads(text: String): Theme = load(text).let { assertNotNull(it.theme, it.problems.joinToString()) }

    /** `RawHeadings` usa `Option<Heading>` sin `present`: vacío es heredar. */
    @Test
    fun `un encabezado vacío se hereda`() {
        assertEquals(ThemeHeading(1.6f, 700), loads(base + "headings:\n  h1:\n  h2: { size: 2, weight: 700 }\n").headings[0])
    }

    /** `deserialize_f32` y `deserialize_u16` leen el texto del valor, con comillas o sin ellas. */
    @Test
    fun `un número entre comillas vale`() {
        assertEquals(ThemeHeading(2.5f, 700), loads(base + "headings:\n  h1: { size: \"2.5\", weight: \"700\" }\n").headings[0])
    }

    @Test
    fun `un tabulador entre la clave y el valor`() {
        assertEquals(7, loads(base + "ui:\n  error:\t\"#000007\"\n")["ui.error"].rgb)
    }

    @Test
    fun `un tabulador antes de un comentario`() {
        assertEquals(7, loads(base + "ui:\n  error: \"#000007\"\t# el rojo\n")["ui.error"].rgb)
    }

    @Test
    fun `un renglón con solo un tabulador`() {
        assertEquals(7, loads(base + "ui:\n  error: \"#000007\"\n\t\n  modified: red\n")["ui.error"].rgb)
    }

    /** Rust no lee `2.5f` como número, ni `700.0` como `u16`. */
    @Test
    fun `lo que no es un número en el escritorio tampoco aquí`() {
        assertNull(load(base + "headings:\n  h1: { size: 2.5f, weight: 700 }\n").theme, "2.5f")
        assertNull(load(base + "headings:\n  h1: { size: 2.5, weight: 700.0 }\n").theme, "700.0")
    }

    /** snakeyaml-engine lanza NumberFormatException, que `YamlNode.parse` no atrapa. */
    @Test
    fun `un escape imposible en android yaml avisa y no lanza`() {
        assertEquals(1, PhoneConfig.read("theme: \"\\UFFFFFFFF\"\n").problems.size)
    }

    @Test
    fun `un escape imposible en una página de tag no lanza`() {
        assertEquals("rust", TagPage.of("rust", "---\ncolor: \"\\UFFFFFFFF\"\n---\n").name)
    }
}
