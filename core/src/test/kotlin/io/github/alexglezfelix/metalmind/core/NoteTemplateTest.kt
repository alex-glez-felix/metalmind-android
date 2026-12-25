package io.github.alexglezfelix.metalmind.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/** Los casos de `render.rs`, `gap.rs`, `load.rs` y `capture.rs` de metalmind-template. */
class NoteTemplateTest {
    private val now = Instant.parse("2026-10-18T21:07:09Z").atZone(ZoneId.of("-06:00"))

    private fun fill(template: String, title: String = "Reunión", written: String = "") =
        NoteTemplate.fill(template, title, now, written)

    companion object {
        @JvmStatic
        fun variables() = listOf(
            Arguments.of("{{date}}", "2026-10-18"),
            Arguments.of("{{time}}", "15:07"),
            Arguments.of("# {{title}}", "# Reunión"),
            Arguments.of("{{date:dddd D [de] MMMM}}", "domingo 18 de octubre"),
            Arguments.of("{{time:HH:mm:ss}}", "15:07:09"),
            Arguments.of("{{date:HH:mm}}", "15:07"),
            Arguments.of("{{ title }} {{ date }}", "Reunión 2026-10-18"),
            Arguments.of("{{date}}{{time}}", "2026-10-1815:07"),
            Arguments.of("{{{title}}}", "{Reunión}"),
            Arguments.of("---\ncreado: {{date}}\n---\n# {{title}}\n", "---\ncreado: 2026-10-18\n---\n# Reunión\n"),
            Arguments.of("ñ {{title}} ü", "ñ Reunión ü"),
            Arguments.of("texto { } }} sin nada", "texto { } }} sin nada"),
        )

        /** Lo mal escrito se queda tal cual, y se dice. */
        @JvmStatic
        fun misspelled() = listOf(
            Arguments.of("a {{autor}} b", listOf("{{autor}}")),
            Arguments.of("{{Date}}", listOf("{{Date}}")),
            Arguments.of("{{}}", listOf("{{}}")),
            Arguments.of("{{title:x}}", listOf("{{title:x}}")),
            Arguments.of("{{date", listOf("{{")),
            Arguments.of("{{date}", listOf("{{")),
            Arguments.of("{{date\n}}", listOf("{{")),
            Arguments.of("{{date:}} {{date:[x}}", listOf("{{date:}}", "{{date:[x}}")),
            Arguments.of("ñandú {{x}}", listOf("{{x}}")),
        )

        /** Con `|` donde tiene que quedar el cursor. */
        @JvmStatic
        fun gaps() = listOf(
            "|",
            "# Plan\n|\nAsistentes:\n",
            "# Plan\n\nFecha: hoy\n\n## Resumen\n|\n## Preguntas\n",
            "# Plan\n\n## Resumen|\n## Notas\n",
            "## Preguntas\n\n- una\n\n## Notas\n|\n",
            "# 2026-10-18|\n",
            "# Plan\n\n## Resumen\n|\n## Preguntas\n\n",
            "## Resumen\n|\n## Preguntas\n",
            "# Plan\n\n## Resumen\nya escrito\n## Notas\n|\n",
            "---\ntags: [x]\n---\n# Plan\n\n## Notas|\n",
            "---\ntags: [x]\n---|\n",
            "Asistentes:\n|\nTemas:\n",
            "---\na: 1\n---\n|\nTexto\n",
            "Texto\nmás|\n",
            "```\n# no\n\n```\n# Sí\n|\n",
            "# Plan\n\n\n### Detalle\n|\n",
            "# Reunión\n|\n",
            "## Resumen\r\n|\r\n## Notas\r\n",
            "## Resumen\n|  \n## Notas\n",
            "Texto\r\n|\r\nmás\r\n",
            "Texto\n|\t\nmás\n",
            "Texto\r\nmás|\r\n",
            // Lo que el escáner del escritorio no toma por encabezado.
            "%%\n# no\n%%\n# Sí\n|\n",
            "#tag\n|\n    # código\n",
            "~~~\n```\n# no\n~~~\n# Sí\n|\n",
        )

        @JvmStatic
        fun written() = listOf(
            Arguments.of("# A\n\n## B\n", "texto\n", "# A\n\n## B\ntexto\n"),
            Arguments.of("# A\n\nx\n\n## B\n\n## C\n", "texto", "# A\n\nx\n\n## B\ntexto\n\n## C\n"),
            Arguments.of("# A\n# B\n", "texto", "# A\ntexto\n# B\n"),
            Arguments.of("# A\n", "texto\n\n", "# A\ntexto\n"),
            Arguments.of("", "texto", "texto\n"),
        )
    }

    @ParameterizedTest
    @MethodSource("variables")
    fun `llena las variables`(template: String, expected: String) {
        assertEquals(expected, fill(template).text)
        assertEquals(emptyList(), fill(template).problems)
    }

    @Test
    fun `lo que se pone no se vuelve a leer`() {
        assertEquals("{{date}}", fill("{{title}}", title = "{{date}}").text)
        assertEquals("# ", fill("# {{title}}", title = "").text)
    }

    @ParameterizedTest
    @MethodSource("misspelled")
    fun `lo mal escrito se deja tal cual`(template: String, problems: List<String>) {
        assertEquals(template, fill(template).text)
        assertEquals(problems, fill(template).problems)
    }

    @Test
    fun `una variable sin cerrar no esconde la siguiente`() {
        val filled = fill("{{date {{title}}", title = "t")
        assertEquals("{{date t", filled.text)
        assertEquals(listOf("{{"), filled.problems)
    }

    @ParameterizedTest
    @MethodSource("gaps")
    fun `dónde queda el cursor`(marked: String) {
        assertEquals(marked.indexOf('|'), NoteTemplate.firstGap(marked.replaceFirst("|", "")), marked)
    }

    @ParameterizedTest
    @MethodSource("written")
    fun `lo ya escrito va donde se empieza a escribir`(template: String, written: String, expected: String) {
        val filled = fill(template, written = written)
        assertEquals(expected, filled.text)
        // Se sigue escribiendo tras lo que ya había.
        assertTrue(filled.text.substring(0, filled.cursor).endsWith("texto"))
    }

    @Test
    fun `la entrevista de la documentación del escritorio`() {
        val template = "---\ntags: [entrevista]\n---\n# {{title}}\n\n{{date:dddd D [de] MMMM [de] YYYY}}, {{time}}\n\n## Resumen\n\n## Preguntas\n"
        val filled = fill(template, title = "Backend senior", written = "Buena comunicación.\n\n")
        assertEquals(
            "---\ntags: [entrevista]\n---\n# Backend senior\n\ndomingo 18 de octubre de 2026, 15:07\n\n" +
                "## Resumen\nBuena comunicación.\n\n## Preguntas\n",
            filled.text,
        )
    }

    @Test
    fun `lo escrito nunca se pierde, ni con marcas ni con variables dentro`() {
        for (text in listOf("{{date}} y {{title}}", "---\na: [1\n---\nx", "  con sangría", "# título", "a\n\nb")) {
            for (template in listOf("", "# {{title}}\n", "Texto\nmás", "## A\n\n## B\n")) {
                assertTrue(text in fill(template, written = text).text, "$text en $template")
            }
        }
        // En blanco no hay nada que guardar: queda la plantilla sola.
        assertEquals(fill("# A\n\n"), fill("# A\n\n", written = " \n"))
    }

    @Test
    fun `CRLF y BOM, como los espera el campo de texto`() {
        assertEquals("# A\n\nb\n", fill("\uFEFF# A\r\n\r\nb\r\n").text)
    }

    @Test
    fun `pregunta el nombre solo si lo usa`() {
        for (yes in listOf("# {{title}}", "{{ title }}", "{{{title}}}", "{{x}} {{title}}")) assertTrue(NoteTemplate.asksTitle(yes), yes)
        for (no in listOf("", "{{date}}", "{{title:x}}", "{{Title}}", "{{title", "title")) assertFalse(NoteTemplate.asksTitle(no), no)
    }

    private fun index(vararg paths: String) =
        VaultIndex.EMPTY.refresh(paths.map { NoteFile("id:$it", 1, 1, it) }) { "" }

    @Test
    fun `las plantillas de la carpeta y sus subcarpetas, en orden`() {
        val vault = index("plantillas/trabajo/semanal.md", "plantillas/entrevista.MD", "plantillas/Diario.md", "plantillas-viejas/x.md", "a/plantillas/y.md", "z.md")
        assertEquals(listOf("Diario", "entrevista", "trabajo/semanal"), NoteTemplate.list(vault, "plantillas").map { it.name })
        assertEquals("id:plantillas/Diario.md", NoteTemplate.list(vault, "plantillas").first().id)
        assertEquals(listOf("semanal"), NoteTemplate.list(vault, "plantillas/trabajo").map { it.name })
        assertEquals(emptyList(), NoteTemplate.list(vault, "otra"))
    }

    @Test
    fun `qué vale como carpeta de plantillas`() {
        assertEquals("plantillas", NoteTemplate.folder(" plantillas/ "))
        assertEquals("meta/plantillas", NoteTemplate.folder("meta/plantillas"))
        for (bad in listOf("", " ", "/", "//", "/x", "../x", "a//b", ".oculta", "a/.b", "a/./b")) assertNull(NoteTemplate.folder(bad), bad)
    }

    @Test
    fun `los tags van en su frontmatter, y el cursor donde siempre`() {
        val filled = NoteTemplate.fill("---\ntags: [reunion]\n---\n# {{title}} ({{date}})\n", "Plan", now, tags = listOf("reunion", "trabajo"))
        assertEquals("---\ntags: [reunion, trabajo]\n---\n# Plan (2026-10-18)\n", filled.text)
        assertEquals(filled.text.length - 1, filled.cursor)
        assertFalse(filled.withoutTags)
        assertEquals("---\ntags: [x]\n---\n", NoteTemplate.fill("", "", now, tags = listOf("x")).text)
        // Lo ya escrito sigue entero, después de ellos.
        assertEquals("---\ntags: [x]\n---\n# A\nmío\n", NoteTemplate.fill("# A\n", "", now, "mío", listOf("x")).text)
    }

    @Test
    fun `si no se le pueden poner los tags, sale tal cual y se dice`() {
        val filled = NoteTemplate.fill("---\ntags: [a\n---\n# {{title}}\n", "Plan", now, tags = listOf("x"))
        assertEquals("---\ntags: [a\n---\n# Plan\n", filled.text)
        assertTrue(filled.withoutTags)
        assertFalse(NoteTemplate.fill("---\ntags: [a\n---\n", "", now).withoutTags)
    }

    @Test
    fun `una plantilla se encuentra con sus acentos de una forma o de la otra`() {
        val vault = index("plantillas/reunio\u0301n.md", "plantillas/Diario.md")
        assertEquals("id:plantillas/reunio\u0301n.md", NoteTemplate.find(vault, "plantillas", "reunión")?.id)
        assertNull(NoteTemplate.find(vault, "plantillas", "diario"))
    }

    // --- Con el frontmatter de lo ya escrito, al cambiar de plantilla ---

    private fun change(first: String, typed: String, second: String): NoteTemplate.Filled =
        NoteTemplate.fill(second, "", now, NoteTemplate.fill(first, "", now).text + typed)

    @Test
    fun `cambiar de plantilla con algo escrito deja un solo frontmatter`() {
        val filled = change("---\ntags: [reunion]\n---\n# Reunión\n\n", "\nacordamos algo\n", "---\ntags: [diario]\n---\n# Día\n\n")
        assertEquals("---\ntags: [reunion, diario]\n---\n# Día\n# Reunión\n\n\nacordamos algo\n", filled.text)
        assertEquals(filled.text.length - 1, filled.cursor)
        // Y otra vez.
        val again = NoteTemplate.fill("---\ntipo: idea\ntags: diario\n---\n", "", now, filled.text)
        assertEquals("---\ntags: [reunion, diario]\ntipo: idea\n---\n# Día\n# Reunión\n\n\nacordamos algo\n", again.text)
    }

    @Test
    fun `de un campo que está en los dos vale lo escrito`() {
        val written = "---\n# mío\nestado: hecho # a mano\nfecha: 2026-01-02\n---\nTexto"
        assertEquals(
            "---\n# mío\nestado: hecho # a mano\nfecha: 2026-01-02\n# de fábrica\ncon:\n  - Ana\n---\n# Junta\nTexto\n",
            NoteTemplate.fill("---\n# de fábrica\nestado: nuevo\ncon:\n  - Ana\n---\n# Junta\n", "", now, written).text,
        )
    }

    @Test
    fun `si solo uno tiene frontmatter`() {
        assertEquals("---\na: 1\n---\n# Junta\nTexto\n", NoteTemplate.fill("# Junta\n", "", now, "---\na: 1\n---\nTexto").text)
        assertEquals("---\na: 1\n---\n# Junta\nTexto\n", NoteTemplate.fill("---\na: 1\n---\n# Junta\n", "", now, "Texto").text)
        // Nada escrito aparte de él.
        assertEquals("---\na: 1\n---\n# Junta\n", NoteTemplate.fill("# Junta\n", "", now, "---\na: 1\n---\n").text)
    }

    @Test
    fun `uno que no se puede juntar va entero en el cuerpo`() {
        for (written in listOf("---\na: [1\n---\nTexto", "---\nno es un campo\n---\nTexto", "---\na: 1\na: 2\n---\nTexto", "---\n{a: 1}\n---\nTexto", "---\nsin cerrar")) {
            assertEquals("---\nb: 2\n---\n# Junta\n$written\n", NoteTemplate.fill("---\nb: 2\n---\n# Junta\n", "", now, written).text)
        }
        // La de la plantilla está rota, o sus tags no lo son.
        for (yaml in listOf("a: [1", "tags: [con espacio]", "tags: {a: 1}")) {
            assertEquals("---\n$yaml\n---\n---\nc: 3\n---\nTexto\n", NoteTemplate.fill("---\n$yaml\n---\n", "", now, "---\nc: 3\n---\nTexto").text)
        }
    }

    @Test
    fun `al azar, juntar no pierde ni un campo ni un renglón de lo escrito`() {
        val random = kotlin.random.Random(11)
        val fields = listOf("tags: [a, b] # x", "tags:\n  - c\n  - d", "tags: e", "tags:", "estado: hecho", "estado: \"a: b\"", "con:\n  - Ana\n  - Luis", "nota: |\n  uno\n\n  dos", "# suelto", "", "x: {y: 1}", "é: ñ 🎉", "z: &q 1", "w: *q")
        val body = listOf("# Título", "", "texto", "- [ ] algo", "---", "```", "%%")
        fun note(chance: Int) = (if (random.nextInt(chance) == 0) "" else "---\n" + fields.shuffled(random).take(random.nextInt(0, 5)).joinToString("") { "$it\n" } + "---\n") + List(random.nextInt(0, 5)) { body.random(random) }.joinToString("\n")
        fun values(text: String) = Frontmatter.split(text)?.yaml?.let { yaml -> try { YamlNode.parse(yaml).let { root -> if (root == null || root.isNull) emptyMap() else root.takeIf { it.isMap }?.entries("x")?.associate { it.key to it.value.content } } } catch (_: ConfigException) { null } }
        var joined = 0
        repeat(100_000) {
            val written = note(6)
            val template = note(4)
            val filled = NoteTemplate.fill(template, "", now, written)
            val mine = values(written)
            assertTrue(filled.cursor in 0..filled.text.length)
            if (written.trimEnd('\n') in filled.text) return@repeat
            joined++
            val now = values(filled.text)
            assertTrue(mine != null && now != null, "<$written> con <$template> da <${filled.text}>")
            for ((key, value) in mine!!) if (key != "tags") assertEquals(value, now!![key], "$key de <$written> con <$template>")
            for ((key, value) in values(template).orEmpty()) if (key != "tags" && key !in mine) assertEquals(value, now!![key], "$key de la plantilla <$template>")
            val tags = TagScanner.tags(filled.text.substring(0, Frontmatter.bodyStart(filled.text)))
            assertTrue(tags.containsAll(TagScanner.tags(written.substring(0, Frontmatter.bodyStart(written)))), "tags de <$written> en <${filled.text}>")
            assertTrue(written.substring(Frontmatter.bodyStart(written)).trimEnd('\n') in filled.text, "cuerpo de <$written> en <${filled.text}>")
        }
        assertTrue(joined > 10_000, "$joined")
    }
}
