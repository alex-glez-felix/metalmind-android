package io.github.alexglezfelix.metalmind.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cuarta revisión independiente: las pruebas de los hallazgos 1 a 3, como las dejó el revisor. */
class Revision4Test {
    private val now = ZonedDateTime.parse("2026-12-25T10:00:00Z")

    private fun index(vararg notes: Pair<String, String>, tagsFolder: String = VaultIndex.TAG_PAGES): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(notes.mapIndexed { n, (p, t) -> NoteFile(p, n + 1L, t.length.toLong()) }, tagsFolder) { texts[it.path] }
    }

    private fun VaultIndex.again(): VaultIndex = ByteArrayOutputStream().also(::write).let { VaultIndex.read(ByteArrayInputStream(it.toByteArray())) }

    @Test
    fun linkRelativoALaCarpetaDeLaNota() {
        val index = index("plan.md" to "", "a/plan.md" to "", "a/indice.md" to "[Plan](./plan.md)")
        assertEquals(listOf("a/indice.md"), index.backlinks("a/plan.md").map { it.path }, "a la que apunta")
        assertEquals(emptyList(), index.backlinks("plan.md").map { it.path }, "a otra del mismo nombre")
    }

    @Test
    fun linkHaciaArriba() {
        val index = index("a/plan.md" to "", "b/c/plan.md" to "", "b/c/d/indice.md" to "[Plan](../plan.md)")
        assertEquals(listOf("b/c/d/indice.md"), index.backlinks("b/c/plan.md").map { it.path })
    }

    @Test
    fun wikilinkRelativo() {
        val index = index("a/plan.md" to "", "a/indice.md" to "[[./plan]]")
        assertEquals(listOf("a/indice.md"), index.backlinks("a/plan.md").map { it.path })
    }

    @Test
    fun empatadasGanaLaDeLaMismaCarpeta() {
        val index = index("a/plan.md" to "", "b/plan.md" to "", "b/indice.md" to "ver [[plan]]")
        assertEquals(listOf("b/indice.md"), index.backlinks("b/plan.md").map { it.path })
    }

    @Test
    fun `P1 la caché recuerda la carpeta de tags del vault`() {
        val seen = index("meta/tags/rust.md" to "---\ncolor: rojo\n---\n", "nota.md" to "algo", tagsFolder = "meta/tags")
        val cold = seen.again()
        // Al abrir, hasta terminar de listar el vault, esto es lo que hay: aquí se crearía la página de un tag nuevo.
        assertEquals("meta/tags", cold.tagsFolder)
        assertEquals(seen.inboxCount, cold.inboxCount)
    }

    @Test
    fun `P3 cambiar de plantilla con algo escrito no saca los tags del frontmatter`() {
        val first = NoteTemplate.fill("---\ntags: [reunion]\n---\n# Reunión\n\n", "", now)
        val written = first.text + "\nacordamos algo\n"
        val second = NoteTemplate.fill("---\ntags: [diario]\n---\n# Día\n\n", "", now, written)
        val tags = index("n.md" to second.text).tags().map { it.name }.toSet()
        assertTrue("reunion" in tags, "tags $tags en <${second.text}>")
    }
}
