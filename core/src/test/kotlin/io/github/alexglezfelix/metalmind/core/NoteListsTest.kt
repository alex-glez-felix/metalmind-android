package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** Las listas que [VaultIndex] da para Inicio y el panel lateral. */
class NoteListsTest {
    /** Ruta, fecha y texto de cada nota. */
    private fun index(vararg notes: Triple<String, Long, String>): VaultIndex {
        val texts = notes.associate { it.first to it.third }
        return VaultIndex.EMPTY.refresh(notes.map { NoteFile("id:${it.first}", it.second, 1, it.first) }) { texts[it.path] }
    }

    private val vault = index(
        Triple("vieja.md", 100, "#Rust"),
        Triple("nueva.md", 300, "Hola"),
        Triple("proyectos/rust/gpui.md", 200, "#rust #gpui"),
        Triple("proyectos/casa.md", 400, "---\ntags: [casa]\n---\nPintar"),
        Triple("proyectos-viejos/x.md", 50, "nada"),
        Triple("tags/rust.md", 500, "El lenguaje"),
    )

    private fun paths(rows: List<NoteRow>) = rows.map { it.path }

    @Test
    fun `recientes, la que cambió hace menos primero`() {
        val home = vault.home(emptyList(), limit = 3)
        assertEquals(listOf("proyectos/casa.md", "nueva.md", "proyectos/rust/gpui.md"), paths(home.recent))
        assertEquals(emptyList(), paths(home.pinned))
    }

    @Test
    fun `con la misma fecha, por ruta`() {
        val same = index(Triple("b.md", 1, ""), Triple("a.md", 1, ""), Triple("c.md", 1, ""))
        assertEquals(listOf("a.md", "b.md", "c.md"), paths(same.home(emptyList()).recent))
    }

    @Test
    fun `las fijadas van aparte, en su orden, y no se repiten`() {
        val home = vault.home(listOf("vieja.md", "nueva.md"))
        assertEquals(listOf("vieja.md", "nueva.md"), paths(home.pinned))
        assertEquals(
            listOf("proyectos/casa.md", "proyectos/rust/gpui.md", "proyectos-viejos/x.md"),
            paths(home.recent),
        )
    }

    @Test
    fun `una página de tag no es reciente, pero se puede fijar`() {
        assertEquals(emptyList(), paths(vault.home(emptyList()).recent).filter { it.startsWith("tags/") })
        assertEquals(listOf("tags/rust.md"), paths(vault.home(listOf("tags/rust.md")).pinned))
        // Lo demás de esa carpeta son notas.
        val others = index(Triple("tags/mi tag.md", 1, ""), Triple("tags/viejo/x.md", 1, ""))
        assertEquals(2, others.home(emptyList()).recent.size)
    }

    @Test
    fun `una fijada que ya no existe no sale ni rompe nada`() {
        val home = vault.home(listOf("borrada.md", "nueva.md"))
        assertEquals(listOf("nueva.md"), paths(home.pinned))
        assertEquals(4, home.recent.size)
        assertEquals(emptyList(), paths(VaultIndex.EMPTY.home(listOf("borrada.md")).pinned))
    }

    @Test
    fun `una carpeta trae las suyas y las de sus subcarpetas, no las de otra que empieza igual`() {
        assertEquals(listOf("proyectos/casa.md", "proyectos/rust/gpui.md"), paths(vault.notes(NoteSource.InFolder("proyectos"))))
        assertEquals(6, vault.notes(NoteSource.InFolder("")).size)
        assertEquals(emptyList(), paths(vault.notes(NoteSource.InFolder("no-esta"))))
    }

    @Test
    fun `las notas de un tag son tantas como su conteo`() {
        for (tag in vault.tags()) assertEquals(tag.notes, vault.notes(NoteSource.Tagged(tag.name)).size, tag.name)
        assertEquals(listOf("proyectos/rust/gpui.md", "vieja.md"), paths(vault.notes(NoteSource.Tagged("RUST"))))
        // Una nota dice `Rust` y otra `rust`: desempata el nombre de su página.
        assertEquals(TagSuggestion("rust", 2), vault.tags().first())
    }

    @Test
    fun `el buzón es lo que no tiene tags, sin las páginas de tag`() {
        assertEquals(listOf("nueva.md", "proyectos-viejos/x.md"), paths(vault.notes(NoteSource.Inbox)))
        assertEquals(2, vault.inboxCount)
        // En una subcarpeta de tags/, o con un nombre que no es de tag, es una nota normal.
        val normal = index(Triple("tags/viejo/x.md", 1, ""), Triple("tags/dos palabras.md", 2, ""), Triple("otra/tags/x.md", 3, ""))
        assertEquals(3, normal.inboxCount)
    }

    @Test
    fun `cada fila trae título, carpeta y fragmento`() {
        val row = vault.notes(NoteSource.Tagged("casa")).single()
        assertEquals(listOf("casa", "proyectos", "Pintar"), listOf(row.title, row.folder, row.excerpt))
        assertEquals("id:proyectos/casa.md", row.id)
        assertEquals("", vault.notes(NoteSource.Tagged("Rust")).last().folder)
    }

    @Test
    fun `el fragmento de una nota que cambió es el nuevo`() {
        val before = index(Triple("a.md", 1, "antes"))
        assertEquals("antes", before.home(emptyList()).recent.single().excerpt)
        val after = before.refresh(listOf(NoteFile("id:a.md", 2, 1, "a.md"))) { "después" }
        assertEquals("después", after.home(emptyList()).recent.single().excerpt)
    }
}
