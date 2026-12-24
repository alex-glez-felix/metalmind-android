package io.github.alexglezfelix.metalmind.core

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Los casos de `tests/metadata.rs` de metalmind-vault, y lo que cambia aquí. */
class TagPageEditTest {
    @TempDir
    lateinit var dir: File

    private val rust = "---\ntitle: Rust  # a mano\ncolor: rojo\naliases: [rs]\nparents:\n  - lenguajes\n\n# fin\n---\nCuerpo.\n"

    private fun named(name: String) = PageChange.Color(TagColor.Named(name))
    private fun apply(page: String, vararg changes: PageChange) = TagPageEdit.apply(page, changes.toList())

    @Test
    fun `una página nueva lleva solo lo elegido`() {
        assertEquals("---\ncolor: naranja\n---\n", TagPageEdit.create(listOf(named("naranja"))))
        assertEquals("---\ncolor: \"#d97706\"\n---\n", TagPageEdit.create(listOf(PageChange.Color(TagColor.Hex(0xd97706)))))
        assertEquals("---\nicon: \"#️⃣\"\nparents: [a, \"2024\"]\n---\n", TagPageEdit.create(listOf(PageChange.Icon(TagIcon.Emoji("#️⃣")), PageChange.Parents(listOf("a", "2024")))))
        assertEquals("", TagPageEdit.create(listOf(PageChange.Color(null), PageChange.Aliases(emptyList()))))
    }

    @Test
    fun `en una página escrita a mano cambia solo ese campo`() {
        assertEquals(rust.replace("rojo", "naranja"), apply(rust, named("naranja")))
        assertEquals(rust.replace("# fin\n", "# fin\nicon: tabler:brand-rust\n"), apply(rust, PageChange.Icon(TagIcon.FromSet("tabler", "brand-rust"))))
        assertEquals(rust.replace("parents:\n  - lenguajes\n", "parents: [lenguajes, \"2024\"]\n"), apply(rust, PageChange.Parents(listOf("lenguajes", "2024", "Lenguajes"))))
        assertEquals(rust.replace("aliases: [rs]\n", ""), apply(rust, PageChange.Aliases(emptyList())))
        // Varios de una vez.
        assertEquals(
            rust.replace("rojo", "azul").replace("[rs]", "[rs, rustlang]").replace("# fin\n", "# fin\nicon: 🦀\n"),
            apply(rust, named("azul"), PageChange.Aliases(listOf("rs", "rustlang")), PageChange.Icon(TagIcon.Emoji("🦀"))),
        )
    }

    @Test
    fun `sin frontmatter recibe uno, y conserva BOM y saltos`() {
        assertEquals("---\ncolor: azul\n---\nDe qué trata.\n", apply("De qué trata.\n", named("azul")))
        assertEquals("\uFEFF---\ncolor: azul\n---\nCon BOM.\n", apply("\uFEFFCon BOM.\n", named("azul")))
        assertEquals("---\ncolor: azul\n---\n", apply("", named("azul")))
        assertEquals("---\r\ncolor: azul\r\nicon: 🦀\r\n---\r\n", apply("---\r\ncolor: azul\r\n---\r\n", PageChange.Icon(TagIcon.Emoji("🦀"))))
        assertEquals("---\n# solo esto\ncolor: azul\n---\n", apply("---\n# solo esto\n---\n", named("azul")))
        assertEquals("---\ncolor: azul\n---\n", apply("---\n---\n", named("azul")))
    }

    @Test
    fun `quitar lo que no hay o poner lo mismo no cambia nada`() {
        assertEquals(rust, apply(rust, PageChange.Icon(null)))
        assertEquals("Texto.\n", apply("Texto.\n", PageChange.Parents(emptyList())))
        assertEquals("---\ncolor: azul\n---\n", apply("---\ncolor: azul\n---\n", named("azul")))
        assertEquals(rust, apply(rust, PageChange.Aliases(listOf("rs"))))
    }

    @Test
    fun `lo que no se puede cambiar sin tocar otra cosa`() {
        for (page in listOf(
            "---\ncolor: [rojo\n---\n",
            "---\n{color: rojo}\n---\n",
            "---\ncolor: rojo\nicon: 🦀\ncolor: azul\n---\n",
            "---\n- lista\n---\n",
            "---\n  color: rojo\n---\n",
            "---\n? color\n: rojo\n---\n",
            "---\ncolor: |\n  rojo\n---\n",
        )) assertNull(apply(page, named("verde")), page)
        // Quitar un ancla rompería a quien la usa.
        assertNull(apply("---\ncolor: &c rojo\notro: *c\n---\n", named("verde")))
        assertTrue(!TagPageEdit.canEdit("---\n{color: rojo}\n---\n"))
        assertTrue(TagPageEdit.canEdit(rust))
    }

    @Test
    fun `lo que aquí no se entiende se queda donde estaba`() {
        val page = "---\naliases: [\"mi alias\", rs, a/b, viejo]\nparents: sin tag\n---\n"
        val seen = TagPage.of("rust", page)
        assertEquals(listOf("rs", "viejo"), seen.aliases)
        assertEquals("---\naliases: [mi alias, rs, a/b, viejo, nuevo]\nparents: sin tag\n---\n", apply(page, PageChange.Aliases(seen.aliases + "nuevo")))
        assertEquals("---\naliases: [mi alias, a/b, viejo]\nparents: sin tag\n---\n", apply(page, PageChange.Aliases(listOf("viejo"))))
        assertEquals("---\naliases: [mi alias, a/b]\nparents: [sin tag, casa]\n---\n", apply(page, PageChange.Aliases(emptyList()), PageChange.Parents(listOf("casa"))))
        // Lo que ni siquiera es un texto, no se toca.
        for (odd in listOf("[rs, [x]]", "[rs, {a: 1}]", "{a: 1}", "[rs, null]")) assertNull(apply("---\naliases: $odd\n---\n", PageChange.Aliases(listOf("rs", "nuevo"))), odd)
    }

    @Test
    fun `el comentario del renglón se queda, y uno en medio de la lista no se pierde`() {
        assertEquals("---\ncolor: azul  # el de la portada\n---\n", apply("---\ncolor: rojo  # el de la portada\n---\n", named("azul")))
        assertEquals("---\r\ncolor: azul # x\r\n---\r\n", apply("---\r\ncolor: \"#fa0\" # x\r\n---\r\n", named("azul")))
        assertEquals("---\naliases: [rs, 😀b]  # ñ 😀\n---\n", apply("---\naliases: [rs]  # ñ 😀\n---\n", PageChange.Aliases(listOf("rs", "😀b"))))
        assertEquals("---\ncolor: azul # pendiente\n---\n", apply("---\ncolor: # pendiente\n---\n", named("azul")))
        assertEquals("---\n# el de la portada\nicon: 🦀\n---\n", apply("---\ncolor: rojo  # el de la portada\nicon: 🦀\n---\n", PageChange.Color(null)))
        for (inner in listOf("aliases:  # míos\n  - rs\n", "aliases:\n  - rs  # corto\n", "aliases:\n- rs\n# en medio\n- x\n", "aliases: [rs, # corto\n  x]\n")) {
            assertNull(apply("---\n$inner---\n", PageChange.Aliases(listOf("rs", "nuevo"))), inner)
        }
    }

    @Test
    fun `un texto se lee como se escribió`() {
        for ((text, yaml) in listOf(
            "rust" to "rust", "2024" to "\"2024\"", "007" to "\"007\"", "-a" to "\"-a\"", "null" to "\"null\"", "True" to "\"True\"",
            "🦀" to "🦀", "#️⃣" to "\"#️⃣\"", "tabler:book" to "tabler:book", "canción" to "canción", "a: b" to "\"a: b\"", "a #b" to "\"a #b\"",
            "a,b" to "\"a,b\"", "di\"ce" to "\"di\\\"ce\"", "c:\\x" to "\"c:\\\\x\"",
        )) assertEquals(yaml, TagPageEdit.scalar(text))
    }

    @Test
    fun `al azar, solo cambia lo pedido o no se toca`() {
        val random = Random(21)
        val fields = listOf(
            "color: rojo", "color: \"#fa0\"  # nota", "icon: 🦀", "icon: tabler:book", "aliases: [rs, Rustlang]", "aliases:\n- rs\n# en medio\n- x", "parents: lenguajes",
            "parents:\n    - a\n    - b", "title: |\n  color: no\n  # tampoco", "otra: {color: 1, x: [2]}", "# comentario", "", "nota: \"varias\n  líneas\"", "'color': verde", "😀: 1", "aliases:",
        )
        val changes = listOf(
            named("azul"), PageChange.Color(null), PageChange.Color(TagColor.Hex(0x123456)), PageChange.Icon(TagIcon.Emoji("👩‍💻")), PageChange.Icon(null),
            PageChange.Aliases(listOf("uno", "007")), PageChange.Aliases(emptyList()), PageChange.Parents(listOf("null", "ñu")),
        )
        var done = 0
        repeat(20_000) {
            val eol = if (random.nextInt(4) == 0) "\r\n" else "\n"
            val yaml = List(random.nextInt(0, 6)) { fields.random(random) }.joinToString("") { it.replace("\n", eol) + eol }
            val page = (if (random.nextInt(4) == 0) "\uFEFF" else "") + "---$eol$yaml---$eol" + "cuerpo e\u0301$eol"
            val change = changes.random(random)
            val key = TagPageEdit.key(change)
            val edited = apply(page, change) ?: return@repeat
            done++
            // Los renglones que no son del campo siguen, en orden y con sus bytes.
            fun others(text: String): List<String> {
                val lines = text.split('\n')
                val at = lines.indexOfFirst { it.startsWith("$key:") || it.startsWith("'$key':") }
                return if (at < 0) lines else lines.take(at)
            }
            val prefix = others(page)
            assertEquals(prefix.dropLastWhile { it.trimEnd() == "---" || it.isBlank() || it.startsWith("cuerpo") }, edited.split('\n').take(prefix.dropLastWhile { it.trimEnd() == "---" || it.isBlank() || it.startsWith("cuerpo") }.size), "<$page> <$edited>")
            assertTrue(edited.endsWith("---$eol" + "cuerpo e\u0301$eol"), "<$page> <$edited>")
            for (comment in listOf("# comentario")) assertEquals(page.split(comment).size, edited.split(comment).size, "<$page> <$edited>")
        }
        assertTrue(done > 10_000, "$done")
    }

    @Test
    fun `se guarda en la página como esté, si ese campo no cambió por fuera`() {
        val disk = Disk().apply { text = rust }
        val writer = NoteWriter(disk, FileEditJournal(File(dir, "ediciones")))
        val appends = object : AppendDrafts {
            override fun load(note: String) = ""
            override fun save(note: String, text: String) = Unit
        }
        val drafts = FileNoteDrafts(File(dir, "borradores"))
        val editing = NoteEditing(writer, drafts, NoteAppender(writer, appends))
        val seen = TagPage.of("rust", rust)
        disk.text = rust + "Más.\n"
        assertEquals(SaveResult.Saved, editing.change(NOTE, NoteEdit.PageFields(seen, listOf(named("azul")))))
        assertEquals(rust.replace("rojo", "azul") + "Más.\n", disk.text)
        assertEquals(SaveResult.Changed, editing.change(NOTE, NoteEdit.PageFields(seen, listOf(named("verde")))))
        assertEquals(SaveResult.Saved, editing.change(NOTE, NoteEdit.PageFields(seen, listOf(PageChange.Icon(TagIcon.Emoji("🦀"))))))
        disk.text = "---\n{color: rojo}\n---\n"
        assertEquals(EditResult.Reason.Frontmatter, assertIs<SaveResult.NotEditable>(editing.change(NOTE, NoteEdit.PageFields(seen, listOf(named("verde"))))).reason)
        disk.text = null
        assertEquals(SaveResult.Gone, editing.change(NOTE, NoteEdit.PageFields(seen, listOf(named("verde")))))
        // Lo que se editaba en la página no se pierde: se junta después.
        disk.text = rust
        editing.keep(NoteDraft(NOTE, rust.toByteArray(), rust + "escrito\n", 0))
        assertEquals(SaveResult.Saved, editing.change(NOTE, NoteEdit.PageFields(seen, listOf(named("azul")))))
        assertIs<EditorResult.Saved>(editing.save(assertNotNull(drafts.load(NOTE))))
        assertEquals(rust.replace("rojo", "azul") + "escrito\n", disk.text)
    }

    @Test
    fun `si muere en cualquier paso, la página queda como antes o como después`() {
        val after = rust.replace("rojo", "un-color-mucho-más-largo")
        var at = 0
        while (true) {
            dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
            val disk = Disk { if (it == at) throw Killed() }.apply { text = rust }
            fun editing() = NoteWriter(disk, CutJournal(File(dir, "ediciones"), disk)).let { writer ->
                NoteEditing(writer, FileNoteDrafts(File(dir, "borradores")), NoteAppender(writer, object : AppendDrafts {
                    override fun load(note: String) = ""
                    override fun save(note: String, text: String) = Unit
                }))
            }
            runCatching { editing().change(NOTE, NoteEdit.PageFields(TagPage.of("", rust), listOf(named("un-color-mucho-más-largo")))) }
            val reached = disk.steps > at
            disk.before = {}
            editing().recover { true }
            assertTrue(disk.text == rust || disk.text == after, "corte $at: <${disk.text}>")
            assertEquals(0, File(dir, "ediciones").listFiles().orEmpty().size, "corte $at")
            if (!reached) break
            at++
        }
        assertTrue(at > 20)
    }

    private fun index(vararg notes: Pair<String, String>): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(texts.keys.map { NoteFile("id:$it", 1, 1, it) }) { texts[it.path] }
    }

    @Test
    fun `lo que se sabe de un tag al personalizarlo`() {
        val vault = index("tags/rust.md" to rust, "tags/flujo.md" to "---\n{color: rojo}\n---\n", "a.md" to "#Gpui #gpui #Gpui #nota #rs", "b.md" to "#Gpui")
        val details = vault.tagDetails("RS")
        assertEquals(listOf("rust", "id:tags/rust.md", true), listOf(details.name, details.pageId, details.editable))
        assertEquals(listOf("rs"), details.page.aliases)
        val new = vault.tagDetails("gpui")
        assertEquals(listOf("Gpui", null, true), listOf(new.name, new.pageId, new.editable))
        assertTrue(!vault.tagDetails("flujo").editable)
        assertEquals("nuevo", vault.tagDetails("nuevo").name)
    }

    @Test
    fun `avisos de alias`() {
        val vault = index("tags/rust.md" to rust, "tags/otro.md" to "", "tags/x.md" to "---\naliases: [equis]\n---\n", "a.md" to "#nota")
        assertEquals(VaultIndex.AliasIssue.Taken to "otro", vault.aliasIssue("Otro", "rust"))
        assertEquals(VaultIndex.AliasIssue.Taken to "x", vault.aliasIssue("equis", "rust"))
        assertEquals(VaultIndex.AliasIssue.Absorbs to "nota", vault.aliasIssue("nota", "rust"))
        for (free in listOf("rs", "rust", "nuevo")) assertNull(vault.aliasIssue(free, "rust"), free)
    }

    @Test
    fun `la vuelta que cerraría un padre`() {
        val vault = index(
            "tags/gpui.md" to "---\nparents: [rs, ui]\n---\n",
            "tags/rust.md" to rust,
            "tags/x.md" to "---\nparents: [y]\n---\n",
            "tags/y.md" to "---\nparents: [x]\n---\n",
        )
        assertEquals(listOf("lenguajes", "gpui", "rust", "lenguajes"), vault.loopWith("lenguajes", listOf("ui", "GPUI")))
        assertEquals(listOf("rust", "rust"), vault.loopWith("rust", listOf("rs")))
        assertEquals(emptyList(), vault.loopWith("gpui", listOf("rust", "ui", "nuevo")))
        // Una que ya había, y no pasa por él.
        assertEquals(emptyList(), vault.loopWith("gpui", listOf("x")))
    }

    @Test
    fun `buscar un ícono`() {
        val set = Tabler.load()
        val search = IconSearch(set.names)
        for (name in IconSearch.known.toSet()) assertTrue(search.find(name).isNotEmpty(), name)
        for (name in search.find("", limit = 500)) assertNotNull(set[name], name)
        assertEquals("book", search.find("book").first())
        assertEquals("book", search.find("Libro").first())
        assertTrue("home-heart" in search.find("casa corazón"))
        assertTrue(search.find("cafe").first() == "coffee")
        assertEquals(emptyList(), search.find("zzzz"))
        assertEquals(60, search.find("a").size)
    }

    @Test
    fun `la plantilla que pide`() {
        assertEquals("---\ntemplate: trabajo/semanal\n---\n", TagPageEdit.create(listOf(PageChange.Template("trabajo/semanal"))))
        assertEquals(rust.replace("# fin\n", "# fin\ntemplate: reunión\n"), apply(rust, PageChange.Template("reunión")))
        val page = "---\ntemplate: vieja  # a mano\ncolor: rojo\n---\nTexto\n"
        assertEquals(page.replace("vieja", "\"Con espacios: y # signos\""), apply(page, PageChange.Template("Con espacios: y # signos")))
        assertEquals("---\n# a mano\ncolor: rojo\n---\nTexto\n", apply(page, PageChange.Template(null)))
        // Una que no vale no se escribe.
        assertNull(apply(page, PageChange.Template("../fuera")))
        for (name in listOf("007", "null", "a, b", "[x]", "- x", "#uno", "di \"eso\"", "reunio\u0301n")) {
            assertEquals(name, TagPage.of("x", assertNotNull(apply(page, PageChange.Template(name)), name)).template)
        }
    }

    @Test
    fun `si la plantilla de la página cambió por fuera, no se pisa`() {
        val seen = TagPage.of("", "---\ntemplate: a\n---\n")
        val change = NoteEdit.PageFields(seen, listOf(PageChange.Template("b")))
        assertEquals(EditResult.Changed, NoteEditor.apply("---\ntemplate: c\n---\n".toByteArray(), change))
        assertIs<EditResult.Edited>(NoteEditor.apply("---\ntemplate: a\ncolor: azul\n---\n".toByteArray(), change))
    }
}
