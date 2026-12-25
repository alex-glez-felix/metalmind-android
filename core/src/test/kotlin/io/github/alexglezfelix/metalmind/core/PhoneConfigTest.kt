package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneConfigTest {
    private fun problems(text: String) = PhoneConfig.read(text).problems.map { it.toString() }

    @Test
    fun `todas las claves`() {
        val read = PhoneConfig.read(
            """
            theme: { light: papel, dark: metalmind-oscuro }
            font:
              size: 18
            text:
              editor: { line_height: 1.6 }
            editor:
              padding:
                horizontal: 20
            """.trimIndent(),
        )
        assertEquals(emptyList(), read.problems)
        assertEquals(PhoneConfig(ThemeChoice.BySystem("papel", "metalmind-oscuro"), 18f, 1.6f, 20f), read.config)
        assertEquals(1 to 17, read.themeAt.getValue("papel").let { it.line to it.column })
        assertEquals(ThemeChoice.Always("telefono"), PhoneConfig.read("theme: telefono").config.theme)
        assertEquals(PhoneConfig(fontSize = 12.5f), PhoneConfig.read("{\"font\": {\"size\": 12.5}}").config)
    }

    @Test
    fun `vacío no dice nada`() {
        for (text in listOf("", "# nada\n", "~", "font:\ntext:\n  editor:\n")) {
            val read = PhoneConfig.read(text)
            assertEquals(PhoneConfig(), read.config, text)
            assertEquals(emptyList(), read.problems, text)
        }
    }

    @Test
    fun `un valor equivocado no se lleva a los demás`() {
        val read = PhoneConfig.read("font: { size: 90 }\ntext: { editor: { line_height: mucho } }\ntheme: a b\neditor:\n  padding: { horizontal: 8 }\n")
        assertEquals(PhoneConfig(padding = 8f), read.config)
        assertEquals(
            listOf(
                ".metalmind/android.yaml:1:15: font.size va de 10 a 24, no 90",
                ".metalmind/android.yaml:2:32: text.editor.line_height debe ser un número",
                ".metalmind/android.yaml:3:8: `a b` no es un nombre de tema válido: solo letras, números, `-` y `_`",
            ),
            read.problems.map { it.toString() },
        )
    }

    @Test
    fun `lo que el teléfono no usa avisa`() {
        val read = PhoneConfig.read("font:\n  family: Iosevka\n  size: 14\neditor:\n  number: true\nvault: ~/Notas\n")
        assertEquals(PhoneConfig(fontSize = 14f), read.config)
        assertEquals(
            listOf(
                ".metalmind/android.yaml:2:3: el teléfono no usa `font.family`, se ignora",
                ".metalmind/android.yaml:5:3: el teléfono no usa `editor.number`, se ignora",
                ".metalmind/android.yaml:6:1: el teléfono no usa `vault`, se ignora",
            ),
            read.problems.map { it.toString() },
        )
    }

    @Test
    fun `roto dice la línea`() {
        assertTrue(problems("font:\n  size: 14\n family: x\n").single().startsWith(".metalmind/android.yaml:3:2: YAML mal escrito"))
        assertEquals(".metalmind/android.yaml:2:1: la clave `font` está repetida", problems("font: { size: 14 }\nfont: { size: 15 }\n").single())
        for (text in listOf("- a", "3", "theme: { light: a }", "theme: { claro: a, dark: b }", "theme: [a]", "theme: ~", "font: 3", "font: { size: ~ }", "font: { size: .nan }", "font: { size: \"14f\" }")) {
            assertEquals(1, problems(text).size, text)
            assertEquals(PhoneConfig(), PhoneConfig.read(text).config, text)
        }
    }

    @Test
    fun `la copia guardada vuelve igual`() {
        for (config in listOf(PhoneConfig(), PhoneConfig(ThemeChoice.BySystem("a", "b"), 18f, 1.6f, 0f), PhoneConfig(padding = 4f))) {
            assertEquals(config, PhoneConfig.decode(config.encode()))
        }
        assertEquals(PhoneConfig(), PhoneConfig.decode(null))
        assertEquals(PhoneConfig(), PhoneConfig.decode("x"))
    }

    @Test
    fun `gana lo último que se cambió`() {
        // Sin nada, lo de fábrica; con el archivo, lo suyo.
        assertEquals(Setting(null, Setting.Origin.Factory, null), Setting.of(null, null))
        assertEquals(Setting(18f, Setting.Origin.File, 18f), Setting.of(null, 18f))
        // Elegido en Ajustes cuando el archivo decía 18.
        val chosen = Chosen(20f, over = 18f)
        assertEquals(Setting(20f, Setting.Origin.App, 18f), Setting.of(chosen, 18f))
        // El archivo cambia después: gana él. Si deja de decirlo, sigue lo elegido.
        assertEquals(Setting(14f, Setting.Origin.File, 14f), Setting.of(chosen, 14f))
        assertEquals(Setting(20f, Setting.Origin.App, null), Setting.of(chosen, null))
        // Elegido sin archivo, y luego aparece uno.
        assertEquals(Setting.Origin.File, Setting.of(Chosen(20f, over = null), 18f).origin)
    }

    @Test
    fun `solo cambian los tabuladores que separan`() {
        fun spaced(text: String) = YamlNode.withoutTabs(text)
        assertEquals("a: 1", spaced("a:\t1"))
        assertEquals("- a  # x\n \nb: c ", spaced("-\ta\t # x\n\t\nb: c\t"))
        assertEquals("a: [1, 2]", spaced("a: [1,\t2]"))
        // La sangría, y los de un texto, no.
        for (same in listOf("a:\n\tb: 1", "a: b\tc", "a: \"x:\ty\"", "a: 'x\t# y'", "a: \"x\\\"\t# y\"", "a: |\n  x:\t1\t\n\n  - \ty\n", "a: \"x\n  y:\tz\"", "don't: b\tc")) assertEquals(same, spaced(same))
        // Después del texto, otra vez.
        assertEquals("a: >-\n  x\ty\nb: 1", spaced("a: >-\n  x\ty\nb:\t1"))
        val random = kotlin.random.Random(3)
        repeat(50_000) {
            val text = List(random.nextInt(1, 14)) { listOf("a", ":", "\t", " ", "\n", "#", "\"", "'", "-", "|", "[", "]", ",", "\\", "  ").random(random) }.joinToString("")
            val done = spaced(text)
            assertEquals(text.length, done.length)
            assertEquals(text.replace('\t', ' '), done.replace('\t', ' '))
        }
    }

    @Test
    fun `nada de lo que diga el archivo lanza`() {
        val random = kotlin.random.Random(4)
        val pieces = listOf("theme:", "font:", "size:", " ", "\n", "\n  ", "\t", "\"", "'", "\\U", "\\x", "\\u12", "FFFFFFFF", "&a", "*a", "!!int", "!<", "%TAG", "---", "...", "{", "}", "[", "]", ",", "|", ">", "9", "1e999", "?", "\u0000", "\uD800", "@", "`")
        repeat(100_000) {
            val text = List(random.nextInt(1, 12)) { pieces.random(random) }.joinToString("")
            PhoneConfig.read(text)
            TagPage.of("x", "---\n$text\n---\n")
            Themes(mapOf("a" to text)).load("a")
        }
    }
}
