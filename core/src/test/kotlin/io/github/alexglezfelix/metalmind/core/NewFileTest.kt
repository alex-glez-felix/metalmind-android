package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NewFileTest {
    private class Files(vararg names: String) : NoteFolder {
        val files = linkedMapOf(*names.map { it to "de antes" }.toTypedArray())
        override fun names() = files.keys.toList()
        override fun create(name: String, content: String) = files.putIfAbsent(name, content) == null
    }

    @Test
    fun `crea con ese nombre y ese contenido, también vacío`() {
        val folder = Files()
        assertTrue(NewFile.create(folder, "cancio\u0301n", ""))
        assertTrue(NewFile.create(folder, "entrevista", "## A\n\n"))
        assertEquals(mapOf("canción.md" to "", "entrevista.md" to "## A\n\n"), folder.files.toMap())
    }

    @Test
    fun `si ya está no la pisa ni crea otra`() {
        val folder = Files("Rust.md", "cancio\u0301n.md")
        for (name in listOf("Rust", "rust", "canción", "CANCIÓN")) assertFalse(NewFile.create(folder, name, "nuevo"), name)
        assertEquals(setOf("de antes"), folder.files.values.toSet())
        assertEquals(2, folder.files.size)
    }

    @Test
    fun `una plantilla conserva la sección vacía del final`() {
        assertEquals("## A\n\n", NewFile.template("## A\n\n"))
        assertEquals("## A\n", NewFile.template("## A"))
        val saved = NewFile.template("# {{title}}\n\n## Notas\n\n")
        assertEquals(saved.length - 1, NoteTemplate.firstGap(saved))
    }

    @Test
    fun `los nombres que Windows reserva`() {
        for (name in listOf("con", "NUL", "com1", "Lpt9")) assertTrue(NewFile.reservedInWindows(name), name)
        for (name in listOf("console", "com", "com0", "com10", "rust")) assertFalse(NewFile.reservedInWindows(name), name)
    }

    private class Chosen(vararg names: String, val renames: Map<String, String> = emptyMap(), val racing: String? = null) : ChosenFolder {
        val folders = names.map { ChosenFolder.Child("id:$it", it.removeSuffix("!"), !it.endsWith("!")) }.toMutableList()
        override fun children() = folders.toList()
        override fun createFolder(name: String): ChosenFolder.Child {
            racing?.let { folders += ChosenFolder.Child("id:$it", it, true) }
            val given = renames[name] ?: name
            return ChosenFolder.Child("id:$given", given, true).also { folders += it }
        }
        override fun delete(child: ChosenFolder.Child) {
            folders -= child
        }
    }

    @Test
    fun `usa la carpeta que hay y si falta la crea`() {
        assertEquals("id:tags", Chosen("tags").exactFolder("tags"))
        val empty = Chosen()
        assertEquals("id:tags", empty.exactFolder("tags"))
        assertEquals("id:tags", empty.exactFolder("tags"))
        assertEquals(1, empty.folders.size)
    }

    @Test
    fun `con otras mayúsculas, o si es un archivo, lo dice y no crea nada`() {
        for (chosen in listOf(Chosen("Tags"), Chosen("tags!"))) {
            assertFailsWith<IOException> { chosen.exactFolder("tags") }
            assertEquals(1, chosen.folders.size)
        }
    }

    @Test
    fun `si aparece mientras se crea, usa esa y no deja otra`() {
        val chosen = Chosen(renames = mapOf("tags" to "tags (1)"), racing = "tags")
        assertEquals("id:tags", chosen.exactFolder("tags"))
        assertEquals(listOf("tags"), chosen.folders.map { it.name })
    }

    @Test
    fun `el nombre de una plantilla se busca en su carpeta`() {
        val index = VaultIndex.EMPTY.refresh(listOf("plantillas/Diario.md", "suelta.md").map { NoteFile(it, 1, 1, it) }) { "" }
        assertEquals(NoteTitle.Problem.Taken, NoteTitle.problem("diario", index, "plantillas"))
        assertEquals(null, NoteTitle.problem("suelta", index, "plantillas"))
    }
}
