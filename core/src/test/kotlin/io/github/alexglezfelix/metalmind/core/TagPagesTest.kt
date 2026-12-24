package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Los tags con página (05-tags §6 y §7), como `tags/mod.rs` y `graph.rs` de Metalmind. */
class TagPagesTest {
    private fun index(vararg notes: Pair<String, String>, folder: String = "tags"): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(texts.keys.map { NoteFile("id:$it", 1, 1, it) }, folder) { texts[it.path] }
    }

    private fun tags(index: VaultIndex) = index.tags().map { it.name to it.notes }

    @Test
    fun `un tag con página y sin notas está en el panel y en las sugerencias`() {
        val vault = index("a.md" to "#casa", "tags/Rust.md" to "")
        assertEquals(listOf("casa" to 1, "Rust" to 0), tags(vault))
        assertEquals(listOf(TagSuggestion("Rust", 0)), vault.suggestions("ru"))
        assertEquals(emptyList(), vault.notes(NoteSource.Tagged("rust")))
        assertEquals(0, vault.inboxCount)
    }

    @Test
    fun `el nombre de la página cuenta como una forma más`() {
        assertEquals(listOf("rust" to 1), tags(index("a.md" to "#Rust", "tags/rust.md" to "").let { it }).map { it.first.lowercase() to it.second })
        // Empate de una a una: la primera en orden de bytes.
        assertEquals("Rust", index("a.md" to "#rust", "tags/Rust.md" to "").tags().single().name)
        assertEquals("rust", index("a.md" to "#rust #rust", "tags/Rust.md" to "").tags().single().name)
    }

    @Test
    fun `lo que dice la página no suma a los tags que nombra`() {
        val vault = index("tags/gpui.md" to "Va con #rust", "a.md" to "#rust")
        assertEquals(listOf("rust" to 1, "gpui" to 0), tags(vault))
        assertEquals(listOf("a.md"), vault.notes(NoteSource.Tagged("rust")).map { it.path })
        // Un tag que solo nombra una página no es de ninguna nota.
        assertEquals(listOf("gpui" to 0), tags(index("tags/gpui.md" to "#rust")))
    }

    @Test
    fun `qué no es una página`() {
        assertEquals(emptyList(), tags(index("tags/mi tag.md" to "", "tags/viejo/x.md" to "", "otra/tags/y.md" to "", "tags.md" to "")))
    }

    @Test
    fun `la carpeta de tags puede ser otra`() {
        val notes = arrayOf("meta/tags/rust.md" to "", "tags/otra.md" to "")
        assertEquals(listOf("rust" to 0), tags(index(*notes, folder = "meta/tags")))
        assertEquals(1, index(*notes, folder = "meta/tags").inboxCount)
        // Cambiarla basta para rehacer el índice, sin releer nada.
        val before = index(*notes)
        val after = before.refresh(notes.map { NoteFile("id:${it.first}", 1, 1, it.first) }, "meta/tags") { error("no relee") }
        assertEquals(listOf("rust" to 0), tags(after))
    }

    @Test
    fun `un tag que ya existe se reconoce por cualquiera de sus nombres`() {
        val vault = index(
            "a.md" to "#Rust #canción",
            "tags/rust.md" to "---\naliases: [rs, \"#óxido\"]\n---\n",
            "tags/js.md" to "---\naliases:\n  - ecma # viejo\n---\n",
        )
        assertEquals("Rust", vault.knownTag("RUST"))
        assertEquals("Rust", vault.knownTag("rs"))
        assertEquals("Rust", vault.knownTag("O\u0301XIDO"))
        assertEquals("js", vault.knownTag("ecma"))
        assertEquals("canción", vault.knownTag("cancio\u0301n"))
        assertNull(vault.knownTag("cancion"))
        assertNull(vault.knownTag("viejo"))
    }

    @Test
    fun `un alias que no aplica no es otro nombre`() {
        // Es el nombre de otro tag con página.
        val taken = index("tags/rust.md" to "---\naliases: rs\n---\n", "tags/rs.md" to "")
        assertEquals("rs", taken.knownTag("rs"))
        // Lo declaran dos: no es de ninguno.
        val disputed = index("tags/rust.md" to "---\naliases: rs\n---\n", "tags/rescript.md" to "---\naliases: rs\n---\n")
        assertNull(disputed.knownTag("rs"))
        // En una nota normal, aliases es una clave más.
        assertNull(index("rust.md" to "---\naliases: rs\n---\n").knownTag("rs"))
    }

    @Test
    fun `dos páginas del mismo tag cuentan como una`() {
        assertEquals(listOf("Rust" to 0), tags(index("tags/rust.md" to "", "tags/Rust.md" to "")))
    }

    @Test
    fun `la carpeta de tags de la config del vault`() {
        assertEquals("meta/tags", TagScanner.text("# config\nviews: []\ntags_folder: meta/tags # aquí\n", "tags_folder"))
        assertNull(TagScanner.text("views: []\n", "tags_folder"))
    }
}
