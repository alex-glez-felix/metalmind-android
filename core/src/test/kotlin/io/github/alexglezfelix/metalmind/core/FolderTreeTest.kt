package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

class FolderTreeTest {
    private val tree = FolderTree.of(
        listOf("suelta.md", "proyectos/rust/gpui.md", "proyectos/rust/zed.md", "proyectos/casa.md", "Árboles/pino.md", "zoo/a/b/hondo.md"),
    )

    private fun rows(vararg open: String) =
        FolderTree.rows(tree, open.toSet()).map { "${"  ".repeat(it.depth)}${it.folder.name} ${it.folder.notes}" }

    @Test
    fun `cada carpeta cuenta sus notas y las de sus subcarpetas`() {
        assertEquals(6, tree.notes)
        assertEquals(listOf("Árboles" to 1, "proyectos" to 3, "zoo" to 1), tree.folders.map { it.name to it.notes })
        assertEquals(Folder("proyectos/rust", 2, emptyList()), tree.folders[1].folders.single())
    }

    @Test
    fun `plegado solo se ven las de arriba, y cada una se abre por su ruta`() {
        assertEquals(listOf("Árboles 1", "proyectos 3", "zoo 1"), rows())
        assertEquals(listOf("Árboles 1", "proyectos 3", "  rust 2", "zoo 1"), rows("proyectos"))
        // Una subcarpeta abierta dentro de una cerrada no se ve.
        assertEquals(listOf("Árboles 1", "proyectos 3", "zoo 1"), rows("zoo/a"))
        assertEquals(listOf("Árboles 1", "proyectos 3", "zoo 1", "  a 1", "    b 1"), rows("zoo", "zoo/a"))
    }

    @Test
    fun `solo se abre la que tiene subcarpetas`() {
        assertEquals(listOf(null, true, null, false), FolderTree.rows(tree, setOf("proyectos")).map { it.open })
    }

    @Test
    fun `una carpeta con solo subcarpetas cuenta lo de ellas`() {
        assertEquals(1, tree.folders.last().notes)
        assertEquals("zoo/a/b", tree.folders.last().folders.single().folders.single().path)
    }

    @Test
    fun `sin notas, o todas en la raíz, no hay carpetas`() {
        assertEquals(Folder("", 0, emptyList()), FolderTree.of(emptyList()))
        assertEquals(Folder("", 2, emptyList()), FolderTree.of(listOf("a.md", "b.md")))
    }
}
