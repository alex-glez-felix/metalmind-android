package io.github.alexglezfelix.metalmind.core

import io.github.alexglezfelix.metalmind.core.ChosenFolder.Child
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChosenFolderTest {
    /** Como el almacenamiento de Android: sin distinguir mayúsculas, y con `(1)` si el nombre ya está. */
    private class Fake(vararg names: String) : ChosenFolder {
        val children = names.map { child(it) }.toMutableList()
        var created = 0

        /** Lo que aparece justo antes de crear la carpeta. */
        var appears: Child? = null

        /** Si el proveedor cambia siempre el nombre. */
        var rename: String? = null

        override fun children() = children.toList()

        override fun createFolder(name: String): Child {
            created++
            appears?.let { children += it }
            val taken = children.any { it.name.equals(name, ignoreCase = true) }
            return child((rename ?: if (taken) "$name (1)" else name) + "/").also { children += it }
        }

        override fun delete(child: Child) {
            children -= child
        }

        companion object {
            /** Con `/` al final, una carpeta. */
            fun child(name: String) = Child("id:$name", name.removeSuffix("/"), name.endsWith("/"))
        }
    }

    @Test
    fun `usa la que hay, con las mayúsculas que tenga`() {
        for (name in listOf("recordings/", "Recordings/", "RECORDINGS/")) {
            val vault = Fake("notas/", name, "recordings-viejas/", "idea.md")
            repeat(2) { assertEquals("id:$name", AudioRecordings.folderIn(vault)) }
            assertEquals(0, vault.created)
        }
    }

    @Test
    fun `si hay varias, la escrita igual, y si no siempre la misma`() {
        assertEquals("id:recordings/", AudioRecordings.folderIn(Fake("RECORDINGS/", "recordings/", "Recordings/")))
        assertEquals("id:RECORDINGS/", AudioRecordings.folderIn(Fake("Recordings/", "RECORDINGS/")))
        assertEquals("id:RECORDINGS/", AudioRecordings.folderIn(Fake("RECORDINGS/", "Recordings/")))
    }

    @Test
    fun `si no hay, la crea una vez`() {
        val vault = Fake("notas/")
        repeat(2) { assertEquals("id:recordings/", AudioRecordings.folderIn(vault)) }
        assertEquals(1, vault.created)
    }

    @Test
    fun `si aparece mientras la crea, usa esa y no deja recordings (1)`() {
        val vault = Fake().apply { appears = Fake.child("Recordings/") }
        assertEquals("id:Recordings/", AudioRecordings.folderIn(vault))
        assertEquals(listOf("Recordings"), vault.children.map { it.name })
    }

    @Test
    fun `si el proveedor le cambia el nombre lo dice y no deja carpetas`() {
        val vault = Fake("notas/").apply { rename = "recordings_" }
        repeat(2) {
            val error = assertFailsWith<IOException> { AudioRecordings.folderIn(vault) }
            assertEquals("la carpeta elegida guardó recordings/ como recordings_/", error.message)
        }
        assertEquals(listOf("notas"), vault.children.map { it.name })
    }

    @Test
    fun `un archivo con ese nombre no se toca, y se dice`() {
        val vault = Fake("Recordings")
        val error = assertFailsWith<IOException> { AudioRecordings.folderIn(vault) }
        assertTrue("un archivo llamado Recordings" in error.message!!, error.message)
        assertEquals(0, vault.created)
        assertEquals(listOf("Recordings"), vault.children.map { it.name })
    }
}
