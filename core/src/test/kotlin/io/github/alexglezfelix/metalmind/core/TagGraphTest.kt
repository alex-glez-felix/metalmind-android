package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Los casos de `tests/panel.rs`, `graph.rs` y `page.rs` de metalmind-vault. */
class TagGraphTest {
    private fun index(vararg notes: Pair<String, String>): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(texts.keys.map { NoteFile("id:$it", 1, 1, it) }) { texts[it.path] }
    }

    private val vault = index(
        "tags/rust.md" to "---\ncolor: naranja\nicon: 🦀\naliases: [Rs]\nparents: [lenguajes]\n---\nNotas de #gpui.\n",
        "tags/gpui.md" to "---\nparents: [rust, ui]\n---\n",
        "tags/archivado.md" to "",
        "p/uno.md" to "#gpui y #Rust",
        "p/dos.md" to "#rs",
        "p/tres.md" to "Sin tags.",
        "otros/Cuatro.md" to "#Rust #ui",
        "otros/cinco.md" to "",
        "otros/seis.md" to "#2024",
    )

    /** El panel con todo abierto, un tag por línea. */
    private fun panel(index: VaultIndex): String {
        var open = emptySet<String>()
        while (true) {
            val rows = index.tagRows(open)
            val more = rows.filter { it.open == false }.map { it.path }
            if (more.isEmpty()) return rows.joinToString("\n") { "  ".repeat(it.depth) + "${it.tag.name} (${it.tag.notes})" + if (it.cycle) " ↻" else "" }
            open = open + more
        }
    }

    private fun paths(index: VaultIndex, tag: String) = index.notes(NoteSource.Tagged(tag)).map { it.path }.sorted()

    @Test
    fun `el panel, con lo que cuelga de cada tag`() {
        assertEquals(
            """
            lenguajes (3)
              Rust (3)
                gpui (1)
            ui (2)
              gpui (1)
            2024 (1)
            archivado (0)
            """.trimIndent(),
            panel(vault),
        )
        // Cerrado, solo los de arriba; con varios padres, se abre en un sitio y no en el otro.
        assertEquals(listOf("lenguajes" to false, "ui" to false, "2024" to null, "archivado" to null), vault.tagRows(emptySet()).map { it.tag.name to it.open })
        assertEquals(listOf("lenguajes", "ui", "ui/gpui", "2024", "archivado"), vault.tagRows(setOf("ui")).map { it.path })
    }

    @Test
    fun `las notas de un tag son las suyas, las de sus alias y las de los que cuelgan de él`() {
        assertEquals(listOf("otros/Cuatro.md", "p/dos.md", "p/uno.md"), paths(vault, "rust"))
        assertEquals(paths(vault, "rust"), paths(vault, "RS"))
        assertEquals(paths(vault, "rust"), paths(vault, "lenguajes"))
        assertEquals(listOf("p/uno.md"), paths(vault, "gpui"))
        for (tag in vault.tags()) assertEquals(tag.notes, paths(vault, tag.name).size, tag.name)
        // Y al buscar es lo mismo.
        assertEquals(listOf("otros/Cuatro.md", "p/dos.md", "p/uno.md"), vault.search("#lenguajes").map { it.path }.sorted())
        assertEquals(listOf("p/uno.md"), vault.search("#ui #gpui").map { it.path })
        // Por su texto, la página de un tag sí se encuentra.
        assertEquals(listOf("tags/rust.md"), vault.search("notas de").map { it.path })
    }

    @Test
    fun `un alias no es un tag aparte, y se encuentra por su nombre`() {
        val names = vault.tags().map { it.name }
        assertTrue("rs" !in names.map { it.lowercase() }, "$names")
        assertEquals(listOf("Rust" to "Rs"), vault.suggestions("rs").map { it.name to it.alias })
        assertEquals(listOf("Rust" to null), vault.suggestions("rust").map { it.name to it.alias })
        assertEquals("Rust", vault.knownTag("RS"))
        // Lo que escribe un alias no cambia la forma del tag.
        assertEquals("rust", index("tags/rust.md" to "---\naliases: [RS]\n---\n", "a.md" to "#RS #RS #RS").tags().single().name)
    }

    @Test
    fun `color e ícono van con el tag, también por su alias`() {
        val rust = vault.suggestions("rust").single()
        assertEquals(TagColor.Named("naranja") to TagIcon.Emoji("🦀"), rust.color to rust.icon)
        assertEquals(mapOf("rust" to TagColor.Named("naranja"), "rs" to TagColor.Named("naranja")), vault.tagColors())
    }

    @Test
    fun `una vuelta de padres no se queda dando vueltas ni esconde a nadie`() {
        val cycle = index("tags/a.md" to "---\nparents: [b]\n---\n", "tags/b.md" to "---\nparents: [a]\n---\n", "n.md" to "#b")
        assertEquals("a (1)\n  b (1)\n    a (1) ↻\nb (1)\n  a (1)\n    b (1) ↻", panel(cycle))
        // Con una salida, la raíz es esa.
        val tail = index("tags/a.md" to "---\nparents: [b, x]\n---\n", "tags/b.md" to "---\nparents: [a]\n---\n")
        assertEquals("x (0)\n  a (0)\n    b (0)\n      a (0) ↻", panel(tail))
        // Su propio padre se ignora.
        assertEquals("a (0)", panel(index("tags/a.md" to "---\nparents: [A]\n---\n")))
    }

    @Test
    fun `qué alias aplican, y un padre puede nombrar uno`() {
        val byAlias = index("tags/rust.md" to "---\naliases: rs\n---\n", "tags/gpui.md" to "---\nparents: '#rs'\n---\n")
        assertEquals("rust (0)\n  gpui (0)", panel(byAlias))
        val taken = index("tags/rust.md" to "---\naliases: [rs]\n---\n", "tags/rs.md" to "", "a.md" to "#rs")
        assertEquals("rs (1)\nrust (0)", panel(taken))
        val disputed = index("tags/rust.md" to "---\naliases: [rs]\n---\n", "tags/rescript.md" to "---\naliases: [rs]\n---\n", "a.md" to "#rs")
        assertEquals("rs (1)\nrescript (0)\nrust (0)", panel(disputed))
    }

    @Test
    fun `un YAML roto o un valor raro no tumba lo demás`() {
        assertEquals(TagPage("x"), TagPage.of("x", "---\ncolor: [rojo\n---\n"))
        assertEquals(TagPage("x"), TagPage.of("x", "sin frontmatter"))
        assertEquals(TagPage("x"), TagPage.of("x", "---\n- lista\n---\n"))
        assertEquals(
            TagPage("x", icon = TagIcon.FromSet("ph", "books"), parents = listOf("a", "2024")),
            TagPage.of("x", "---\ncolor: [rojo, verde]\nicon: ph:books\nparents: [a, con espacio, 2024, '#b/c']\naliases:\notra: {x: 1}\n---\n"),
        )
    }

    @Test
    fun `qué es un color`() {
        assertEquals(TagColor.Hex(0xd97706), TagColor.parse("#d97706"))
        assertEquals(TagColor.Hex(0xffaa00), TagColor.parse("#fa0"))
        assertEquals(TagColor.Named("azul-claro"), TagColor.parse("azul-claro"))
        for (bad in listOf("", "#", "#12", "#ggg", "#12345678", "dos palabras", "1rojo", "-x")) assertNull(TagColor.parse(bad), bad)
        // Sin comillas, en YAML es un comentario.
        assertNull(TagPage.of("x", "---\ncolor: #d97706\n---\n").color)
    }

    @Test
    fun `qué es un ícono`() {
        for (emoji in listOf("🦀", "❤️", "👩‍💻", "👍🏽", "🇲🇽", "1️⃣", "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "★")) assertEquals(TagIcon.Emoji(emoji), TagIcon.parse(emoji), emoji)
        assertEquals(TagIcon.FromSet("tabler", "book-filled"), TagIcon.parse("tabler:book-filled"))
        for (bad in listOf("", "a", "12", "#", "libro", ":book", "tabler:", "tabler:a:b", "tabler:a b", "🦀 x")) assertNull(TagIcon.parse(bad), bad)
    }

    @Test
    fun `muchos tags que cuelgan unos de otros no tardan`() {
        val pages = (0 until 400).map { "tags/t$it.md" to "---\nparents: [t${it + 1}, t${it + 2}]\n---\n" }
        val notes = (0 until 2000).map { "n$it.md" to "#t${it % 400}" }
        val big = index(*(pages + notes).toTypedArray())
        val start = System.nanoTime()
        assertEquals(2000, big.tags().first().notes)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(ms < 3000, "$ms ms")
    }

    private val asking = index(
        "tags/reunion.md" to "---\ntemplate: reunión\n---\n",
        "tags/trabajo.md" to "---\ntemplate: reunión\n---\n",
        "tags/Diario.md" to "---\ntemplate: diario\naliases: [bitacora]\n---\n",
        "tags/rust.md" to "Sin plantilla.\n",
        "tags/straße.md" to "---\ntemplate: calle\n---\n",
        "tags/cancio\u0301n.md" to "---\ntemplate: música\n---\n",
        "tags/semanal.md" to "---\nparents: [reunion]\n---\nHereda nada.\n",
        "tags/fuera.md" to "---\ntemplate: ../fuera\n---\n",
    )

    @Test
    fun `la plantilla que pide un tag`() {
        // Los casos de `tags.rs` de metalmind-template.
        for ((tag, template) in listOf(
            "nuevo" to null, "rust" to null, "con espacio" to null, "reunion" to "reunión", "DIARIO" to "diario",
            "bitacora" to "diario", "STRASSE" to "calle", "canción" to "música", "semanal" to null, "fuera" to null,
        )) assertEquals(template, asking.templateOf(tag), tag)
    }

    @Test
    fun `los tags que piden una plantilla`() {
        assertEquals(listOf("reunion", "trabajo"), asking.tagsAskingFor("reunión"))
        assertEquals(listOf("reunion", "trabajo"), asking.tagsAskingFor("reunio\u0301n"))
        assertEquals(listOf("Diario"), asking.tagsAskingFor("diario"))
        for (none in listOf("semanal", "Diario")) assertEquals(emptyList(), asking.tagsAskingFor(none), none)
    }

    @Test
    fun `qué vale como plantilla de un tag`() {
        for (good in listOf("reunión", "trabajo/semanal", "Con espacios: y # signos")) assertEquals(good, NoteTemplate.name(good))
        for (bad in listOf("", "../fuera", "/absoluta", ".oculta", "a//b", "a/", " trabajo", "trabajo ")) assertNull(NoteTemplate.name(bad), bad)
        assertEquals("trabajo/semanal", TagPage.of("x", "---\ntemplate: trabajo/semanal\n---\n").template)
        for (bad in listOf("[a, b]", "../x", "", "~", "{a: 1}")) assertNull(TagPage.of("x", "---\ntemplate: $bad\n---\n").template, bad)
    }
}
