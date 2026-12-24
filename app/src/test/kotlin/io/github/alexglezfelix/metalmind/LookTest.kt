package io.github.alexglezfelix.metalmind

import androidx.compose.material3.contentColorFor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.alexglezfelix.metalmind.core.Themes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Que con cualquier tema la app se lea, y que los colores sean los del tema. */
class LookTest {
    private fun look(yaml: String) = Look.of(Themes(mapOf("mio" to yaml)).load("mio").theme!!)

    private val dark = Look.of(Themes().load(Themes.DARK).theme!!)
    private val light = Look.of(Themes().load(Themes.LIGHT).theme!!)

    /** Cada texto de la app con el fondo donde cae. */
    private fun pairs(look: Look): Map<String, Pair<Color, Color>> {
        val (scheme, note) = look.scheme to look.note
        val normal = listOf("fondo" to scheme.background, "panel" to scheme.surfaceContainerLow, "menú" to scheme.surfaceContainer, "diálogo" to scheme.surfaceContainerHigh, "elegida" to scheme.secondaryContainer)
        val everywhere = listOf("texto" to scheme.onSurface, "atenuado" to scheme.onSurfaceVariant, "acento" to scheme.primary, "error" to scheme.error)
        val pairs = LinkedHashMap<String, Pair<Color, Color>>()
        for ((on, ground) in normal) for ((what, color) in everywhere) pairs["$what sobre $on"] = color to ground
        pairs["botón"] = scheme.onPrimary to scheme.primary
        pairs["capturar"] = scheme.onPrimaryContainer to scheme.primaryContainer
        pairs["aviso"] = scheme.inverseOnSurface to scheme.inverseSurface
        pairs["acción del aviso"] = scheme.inversePrimary to scheme.inverseSurface
        pairs["# en el panel"] = look.tagMark to scheme.surfaceContainerLow
        pairs["código"] = note.inlineCode to note.inlineCodeGround
        pairs["bloque de código"] = note.text to note.codeGround
        pairs["lenguaje"] = note.fenceInfo to note.codeGround
        pairs["encabezado de tabla"] = note.text to note.tableHead
        pairs["resaltado"] = note.text to note.highlight.compositeOver(scheme.background)
        for ((what, color) in listOf("encabezado" to note.heading, "link" to note.link, "tag" to note.tag, "cita" to note.quote, "viñeta" to note.marker, "fórmula rota" to note.badFormula)) {
            pairs[what] = color to scheme.background
        }
        for ((callout, color) in note.callouts) {
            pairs["callout $callout"] = color to color.copy(alpha = CALLOUT_TINT).compositeOver(scheme.background)
        }
        return pairs
    }

    private fun assertLegible(look: Look, name: String, callouts: Float = Contrast.TEXT) {
        for ((what, colors) in pairs(look)) {
            val ratio = Contrast.ratio(colors.first, colors.second)
            val least = if (what.startsWith("callout")) callouts else Contrast.TEXT
            assertTrue(ratio >= least - 0.02f, "$name, $what: $ratio")
        }
        assertTrue(Contrast.ratio(look.note.done, look.scheme.background) >= Contrast.FAINT - 0.02f, "$name, tarea hecha")
    }

    @Test
    fun `los temas de fábrica se leen`() {
        assertLegible(dark, Themes.DARK)
        assertLegible(light, Themes.LIGHT)
        assertTrue(dark.dark)
        assertFalse(light.dark)
    }

    @Test
    fun `un tema ilegible no deja sin poder leer los ajustes`() {
        val same = "extends: metalmind-oscuro\nroles:\n  text: \"#101010\"\n  text_muted: \"#111111\"\n  accent: \"#101010\"\nui:\n  background: \"#101010\"\n"
        assertLegible(look(same), "todo negro")
        assertLegible(look("extends: metalmind-claro\npalette:\n  fg: \"#ffffff\"\n  blue: \"#ffffff\"\n  green: \"#ffff00\"\n"), "blanco sobre claro")
        // Sobre gris medio ni el negro llega, si además tiñe el fondo del callout.
        assertLegible(callouts = Contrast.FAINT, name = "gris medio", look = look("extends: metalmind-oscuro\npalette:\n  bg: \"#777777\"\n  bg_dark: \"#777777\"\n  bg_highlight: \"#777777\"\n"))
    }

    @Test
    fun `los colores son los del tema si ya se leen`() {
        assertEquals(Color(0xFF1C1F24), dark.scheme.background)
        assertEquals(Color(0xFFD7DAE0), dark.scheme.onSurface)
        assertEquals(Color(0xFF7AA2F7), dark.scheme.primary)
        assertEquals(Color(0xFF9ECE6A), dark.note.tag)
        assertEquals(Color(0xFF7DCFFF), dark.note.link)
        assertEquals(Color(0xFFE0AF68), dark.note.inlineCode)
        assertEquals(Color(0xFF16181D), dark.note.codeGround)
        assertEquals(Color(0xFF2B2F36), light.note.text)
        assertEquals(1.21f, dark.mathScale)
        // La negrita y la cursiva no traen color propio: en una cita van con ella.
        assertEquals(Color.Unspecified, dark.note.bold)
        assertEquals(Color(0xFFFF8080), look("extends: metalmind-oscuro\nsyntax:\n  bold: \"#ff8080\"\n").note.bold)
        // El código de metalmind-claro no llega al mínimo (3.9): se oscurece un poco.
        assertNotEquals(Color(0xFFB35A00), light.note.inlineCode)
    }

    @Test
    fun `lo que va sobre un panel o un menú lleva el color del texto`() {
        for (look in listOf(dark, light)) {
            val scheme = look.scheme
            for (ground in listOf(scheme.background, scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest, scheme.secondaryContainer)) {
                assertEquals(scheme.onSurface, scheme.contentColorFor(ground))
            }
        }
    }

    @Test
    fun `cada callout tiene su color`() {
        assertEquals(Color(0xFFF7768E), dark.note.callouts.getValue(CalloutLook.Danger))
        assertEquals(CalloutLook.entries.toSet(), dark.note.callouts.keys)
        assertEquals(7, dark.note.callouts.values.toSet().size)
    }

    @Test
    fun `contraste`() {
        assertEquals(21f, Contrast.ratio(Color.White, Color.Black), 0.01f)
        assertEquals(Color.White, Contrast.legible(Color.White, listOf(Color.Black)))
        assertTrue(Contrast.ratio(Contrast.legible(Color.Gray, listOf(Color.Gray)), Color.Gray) >= Contrast.TEXT)
        assertEquals(Color.Black, Contrast.over(Color.Yellow, listOf(Color.White, Color.Black)))
    }
}
