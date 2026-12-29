package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VaultListingTest {
    /** Un vault en memoria: las carpetas acaban en `/`. El id de cada cosa es su ruta. */
    private fun listing(vararg paths: String): VaultListing {
        val all = paths.flatMap { path -> path.split('/').runningReduce { a, b -> "$a/$b" }.map { it to (it == path) } }.distinct()
        return VaultListing.of("") { folder ->
            all.filter { it.first.substringBeforeLast('/', "") == folder }
                .map { (path, file) -> VaultListing.Item(path, path.substringAfterLast('/'), !file, 1, 1) }
        }
    }

    @Test
    fun `trae las notas y las imágenes con su ruta`() {
        val listing = listing("a.md", "proyectos/rust/b.MD", "fotos/c.png", "recordings/d.m4a")
        assertEquals(listOf("a.md", "proyectos/rust/b.MD"), listing.notes.map { it.path })
        assertEquals(listOf("fotos/c.png"), listing.images.map { it.path })
    }

    @Test
    fun `lo de la papelera no está en ningún lado`() {
        val texts = mapOf(
            "viva.md" to "aguja #vivo [[borrada]]",
            ".trash/borrada.md" to "aguja #muerto",
            ".trash/carpeta/honda.md" to "aguja #muerto",
            "sub/.trash/otra.md" to "aguja #muerto",
            ".trash/foto.png" to "",
            ".stversions/viva.md" to "aguja #viejo",
        )
        val listing = listing(*texts.keys.toTypedArray())
        assertEquals(listOf("viva.md"), listing.notes.map { it.path })
        assertEquals(emptyList(), listing.images)

        val read = ArrayList<String>()
        val index = VaultIndex.EMPTY.refresh(listing.notes) { note -> texts.getValue(note.path).also { read += note.path } }
        assertEquals(listOf("viva.md"), read)
        assertEquals(1, index.noteCount)
        assertEquals(listOf("viva.md"), index.search("aguja").map { it.path })
        assertEquals(listOf("viva.md"), index.notes(NoteSource.InFolder("")).map { it.path })
        assertEquals(listOf("viva.md"), index.home(listOf(".trash/borrada.md")).recent.map { it.path })
        assertEquals(emptyList(), index.home(listOf(".trash/borrada.md")).pinned)
        assertEquals(listOf("vivo"), index.tags().map { it.name })
        assertEquals(emptyList(), index.folders().folders)
        assertNull(index.resolve("borrada"))
        assertEquals(emptyList(), index.linkSuggestions("borr"))
    }

    @Test
    fun `una nota que se manda sale del índice, y al volver está igual`() {
        val notes = listing("a.md", "sub/b.md").notes
        val texts = mapOf("a.md" to "uno #x", "sub/b.md" to "dos #x #y")
        val index = VaultIndex.EMPTY.refresh(notes) { texts[it.path] }
        val left = index.without("sub/b.md")
        assertEquals(listOf("a.md"), left.notes(NoteSource.InFolder("")).map { it.path })
        assertEquals(listOf("x" to 1), left.tags().map { it.name to it.notes })
        assertEquals(emptyList(), left.search("dos"))
        assertEquals(emptyList(), left.folders().folders)
        assertEquals(left, left.without("no está"))
        // Al leer el vault otra vez, sin ella no hay nada que cambiar; si volvió, se relee.
        assertEquals(left, left.refresh(notes.filter { it.path == "a.md" }) { error("no hace falta leer") })
        assertEquals(2, left.refresh(notes) { texts[it.path] }.noteCount)
    }
}
