package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Los casos de `metalmind-config/tests/themes.rs`: el mismo archivo tiene que dar lo mismo aquí y en el escritorio. */
class ThemesTest {
    private fun themes(vararg files: Pair<String, String>) = Themes(files.toMap())

    private fun theme(text: String): Theme {
        val loaded = themes("mio" to text).load("mio")
        assertEquals(emptyList(), loaded.problems)
        return assertNotNull(loaded.theme)
    }

    /** El primer problema de un tema que no carga. */
    private fun error(text: String, vararg others: Pair<String, String>): ConfigProblem {
        val loaded = themes("a" to text, *others).load("a")
        assertNull(loaded.theme)
        return loaded.problems.first()
    }

    private fun factory(name: String) = assertNotNull(Themes().load(name).theme)

    private val dark = factory(Themes.DARK)

    /** Cada color de un snapshot del escritorio, por su clave. */
    private fun desktop(name: String): Map<String, ThemeColor> {
        val snap = javaClass.getResourceAsStream("/escritorio/themes__$name.snap")!!.reader().readLines()
        val colors = LinkedHashMap<String, ThemeColor>()
        var section = ""
        for (line in snap) {
            Regex("^    (\\w+): \\w+ \\{$").find(line)?.let { section = it.groupValues[1] }
            Regex("^        (\\w+): #(\\w{6})(?: α([\\d.]+))?,$").find(line)?.let {
                val (key, hex, alpha) = it.destructured
                colors["$section.$key"] = ThemeColor(hex.toInt(16), alpha.ifEmpty { "1" }.toFloat())
            }
        }
        return colors
    }

    @Test
    fun `los de fábrica dan los mismos colores que en el escritorio`() {
        for (name in Themes.BUILTIN) {
            val loaded = Themes().load(name)
            assertEquals(emptyList(), loaded.problems, name)
            val colors = desktop(name)
            assertEquals(121, colors.size, "el snapshot se leyó entero")
            assertEquals(colors, loaded.theme!!.colors, name)
        }
    }

    @Test
    fun `las medidas que usa el teléfono`() {
        assertEquals(listOf(1.6f, 1.4f, 1.25f, 1.1f, 1f, 1f), dark.headings.map { it.size })
        assertEquals(listOf(700, 700, 700, 700, 700, 600), dark.headings.map { it.weight })
        assertEquals(Triple(1f, 1.4f, 1.21f), Triple(dark.textSize, dark.lineHeight, dark.mathSize))
    }

    @Test
    fun `un tema extiende y cambia la paleta heredada`() {
        val mine = theme("extends: metalmind-oscuro\npalette:\n  blue: \"#112233\"\nui:\n  error: \"#ff0000\"\n")
        assertEquals("mio", mine.name)
        assertEquals(ThemeColor(0xff0000), mine["ui.error"])
        assertEquals(ThemeColor(0x112233), mine["cursor.insert"])
        assertEquals(ThemeColor(0x112233, 0.3f), mine["ui.selection"])
        assertEquals(dark["ui.background"], mine["ui.background"])
        assertEquals(dark["syntax.bold"], mine["syntax.bold"])
    }

    @Test
    fun `cambiar un rol cambia lo que lo usa`() {
        val mine = theme("extends: metalmind-oscuro\nroles:\n  accent: green\nui:\n  panel_tab: { color: accent, alpha: 0.5 }\n")
        assertEquals(dark["syntax.tag"], mine["ui.picker_match"])
        assertEquals(0.5f, mine["ui.panel_tab"].alpha)
    }

    @Test
    fun `la cadena entre temas del vault`() {
        val a = themes(
            "a" to "extends: b\nui:\n  error: \"#000001\"\n",
            "b" to "extends: metalmind-claro\nui:\n  error: \"#000002\"\n  modified: \"#000003\"\n",
        ).load("a").theme!!
        assertEquals(1, a["ui.error"].rgb)
        assertEquals(3, a["ui.modified"].rgb)
        assertEquals(factory(Themes.LIGHT)["ui.background"], a["ui.background"])
    }

    @Test
    fun `uno del vault reemplaza al de fábrica y puede partir de él`() {
        val own = themes(Themes.DARK to "extends: metalmind-oscuro\nui:\n  error: \"#000009\"\n").load(Themes.DARK)
        assertEquals(emptyList(), own.problems)
        assertEquals(9, own.theme!!["ui.error"].rgb)
        assertEquals(dark["ui.background"], own.theme!!["ui.background"])
    }

    @Test
    fun `extends circular`() {
        val loop = error("extends: b\n", "b" to "# b\nextends: a\n")
        assertEquals("`extends` circular: a → b → a", loop.message)
        assertEquals(Triple(".metalmind/themes/b.yaml", 2, 10), Triple(loop.file, loop.line, loop.column))
        assertEquals("`extends` circular: a → a", error("extends: a\n").message)
        val back = themes(Themes.DARK to "extends: x\n", "x" to "extends: metalmind-oscuro\n").load(Themes.DARK).problems.first()
        assertEquals("`extends` circular: metalmind-oscuro → x → metalmind-oscuro", back.message)
        val self = themes(Themes.DARK to "extends: x\n", "x" to "extends: x\n").load(Themes.DARK).problems.first()
        assertEquals("`extends` circular: metalmind-oscuro → x → x", self.message)
    }

    @Test
    fun `extends a uno que no existe o con un nombre imposible`() {
        val missing = error("extends: nada\n")
        assertEquals(".metalmind/themes/a.yaml:1:10: no existe el tema `nada`", missing.toString())
        for (name in listOf("../fuera", "a/b", ".oculto", "con espacio")) {
            assertTrue("no es un nombre de tema válido" in error("extends: \"$name\"\n").message, name)
        }
    }

    @Test
    fun `sin extends le faltan claves`() {
        val problem = error("ui:\n  background: \"#000000\"\n")
        assertTrue(problem.message.startsWith("al tema `a` le faltan claves: roles.background, roles.surface"), problem.message)
        // El de fábrica copiado entero, sin extends, vale.
        val copy = javaClass.getResourceAsStream("/themes/metalmind-claro.yaml")!!.reader().readText()
        assertEquals(factory(Themes.LIGHT).colors, theme(copy).colors)
    }

    @Test
    fun `encabezados`() {
        val mine = theme("extends: metalmind-oscuro\nheadings:\n  h2: { size: 2.0, weight: 400 }\n")
        assertEquals(ThemeHeading(2f, 400), mine.headings[1])
        assertEquals(dark.headings[0], mine.headings[0])
        for (bad in listOf("size: 9, weight: 700", "size: 1.5, weight: 750", "size: 1.5", "size: 1, weight: 700, color: red")) {
            assertEquals(3, error("extends: metalmind-oscuro\nheadings:\n  h1: { $bad }\n").line, bad)
        }
    }

    @Test
    fun `un color que no existe dice dónde`() {
        val problem = error("extends: metalmind-oscuro\ncursor:\n  insert: { color: azull }\n")
        assertEquals("`azull` no está en la paleta ni es un rol (en cursor.insert)", problem.message)
        assertEquals(3 to 11, problem.line to problem.column)
        assertTrue("un rol nombra la paleta" in error("extends: metalmind-oscuro\nroles:\n  accent: text\n").message)
        val role = error("extends: metalmind-oscuro\npalette:\n  accent: \"#000000\"\n")
        assertEquals("`accent` es un rol: la paleta no puede usar ese nombre", role.message)
        assertEquals(3, role.line)
    }

    @Test
    fun `yaml roto y tipos equivocados`() {
        val broken = error("ui:\n  error: red\n modified: red\n")
        assertEquals(".metalmind/themes/a.yaml" to 3, broken.file to broken.line)
        assertEquals(3 to 9, error("extends: metalmind-oscuro\npalette:\n  blue: 3\n").let { it.line to it.column })
        for (value in listOf("null", "", "3", "true", "[a]", "\"#12\"", "{ alpha: 0.5 }", "{ color: blue, alpha: 2 }", "{ color: blue, alpha: x }")) {
            assertEquals(3, error("extends: metalmind-oscuro\nui:\n  background: $value\n").line, value)
        }
        assertTrue("repetida" in error("extends: metalmind-oscuro\nui:\n  error: red\n  error: blue\n").message)
        // Sin comillas, `#` empieza un comentario.
        assertEquals(3, error("extends: metalmind-oscuro\npalette:\n  blue: #112233\n").line)
    }

    @Test
    fun `una clave desconocida avisa y lo demás se aplica`() {
        val loaded = themes("a" to "extends: metalmind-oscuro\nui:\n  fondo: \"#000000\"\n  error: \"#000001\"\n").load("a")
        assertEquals(1, loaded.theme!!["ui.error"].rgb)
        assertEquals(".metalmind/themes/a.yaml:3:3: clave desconocida `ui.fondo`, se ignora", loaded.problems.single().toString())
        val alpha = themes("a" to "extends: metalmind-oscuro\nui:\n  selection: { color: \"#010203\", alhpa: 0.5 }\n").load("a")
        assertEquals(ThemeColor(0x010203), alpha.theme!!["ui.selection"])
        assertEquals("clave desconocida `ui.selection.alhpa`, se ignora", alpha.problems.single().message)
        assertEquals(3 to 34, alpha.problems.single().let { it.line to it.column })
    }

    @Test
    fun `si falla, el error va primero y los avisos se quedan`() {
        val loaded = themes("a" to "extends: b\nui:\n  fondo: \"#000000\"\n", "b" to "ui:\n  selction: \"#000000\"\n").load("a")
        assertNull(loaded.theme)
        assertTrue("le faltan claves" in loaded.problems[0].message)
        assertEquals(listOf(3, 2), loaded.problems.drop(1).map { it.line })
    }

    @Test
    fun `el que no carga deja el de fábrica, aunque el del vault se llame igual`() {
        val loaded = themes("a" to "ui: [", Themes.DARK to "ui: [").loadOr("a", Themes.DARK)
        assertEquals(dark, loaded.theme)
        assertEquals(1, loaded.problems.size)
        assertEquals(dark, themes(Themes.DARK to "ui: [").loadOr(Themes.DARK, Themes.DARK).theme)
        assertEquals("no existe el tema `borrado`", themes().loadOr("borrado", Themes.LIGHT).problems.single().message)
    }

    @Test
    fun `vacío, JSON, anclas y archivos hechos con mala idea`() {
        assertTrue("le faltan claves" in error("").message)
        assertTrue("le faltan claves" in error("# nada\n").message)
        assertEquals(5, theme("{\"extends\": \"metalmind-oscuro\", \"ui\": {\"error\": \"#000005\"}}")["ui.error"].rgb)
        assertEquals(7, theme("\uFEFFextends: metalmind-oscuro\r\nui:\r\n  error: &e \"#000007\"\r\n  modified: *e\r\n")["ui.modified"].rgb)
        for (text in listOf("[".repeat(100_000), "a: &a [*a]\nui: *a\n", "x: 1\n---\ny: 2\n", "\t- x", "%YAML 9", "x".repeat(300_000), "\u0000", "&a : *a", "ui: !!binary x")) {
            assertNotEquals("", error(text).message)
        }
        val laughs = "a0: &a0 [x]\n" + (1..40).joinToString("") { "a$it: &a$it [*a${it - 1}, *a${it - 1}]\n" }
        assertTrue("mal escrito" in error(laughs).message)
    }

    @Test
    fun `al azar nunca lanza`() {
        val lines = javaClass.getResourceAsStream("/themes/metalmind-oscuro.yaml")!!.reader().readLines()
        val random = Random(20261224)
        repeat(300) {
            val text = lines.filter { random.nextInt(12) != 0 }.joinToString("\n") { line ->
                if (random.nextInt(20) == 0 && line.isNotEmpty()) line.removeRange(random.nextInt(line.length).let { it..it }) else line
            }
            val loaded = themes("a" to text).load("a")
            assertTrue(loaded.theme != null || loaded.problems.isNotEmpty())
        }
    }

    @Test
    fun `la copia guardada vuelve igual, y una rota no sirve`() {
        assertEquals(dark, Theme.decode(dark.encode()))
        for (text in listOf("", "tema 0", dark.encode().dropLast(3).replace("tema 1", "tema 0"), dark.encode().replace("ui.background ", "ui.background"))) {
            assertNull(Theme.decode(text))
        }
    }

    @Test
    fun `los que se pueden elegir`() {
        val themes = themes("zeta" to "", "alfa" to "", Themes.LIGHT to "")
        assertEquals(listOf(Themes.DARK, Themes.LIGHT, "alfa", "zeta"), themes.names)
        assertEquals(listOf(false, true, true, true), themes.names.map(themes::isUser))
    }

    @Test
    fun `lo elegido`() {
        for (choice in listOf(ThemeChoice.DEFAULT, ThemeChoice.Always("mio"), ThemeChoice.BySystem("claro", "telefono"))) {
            assertEquals(choice, ThemeChoice.decode(choice.encode()))
        }
        for (text in listOf(null, "", " ", "a b c", "a/b")) assertNull(ThemeChoice.decode(text))
        assertEquals(listOf("a", "b"), listOf(false, true).map(ThemeChoice.BySystem("a", "b")::name))
        assertEquals("telefono", ThemeChoice.DEFAULT.name(dark = true))
    }
}
