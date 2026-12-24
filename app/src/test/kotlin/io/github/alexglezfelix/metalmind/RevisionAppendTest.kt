package io.github.alexglezfelix.metalmind

import androidx.compose.ui.text.input.TextFieldValue
import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.AppendResult
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import io.github.alexglezfelix.metalmind.core.NoteWriter
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

/** De la revisión independiente del editor (tmp/revision-editor), sin cambios: lo que toca a agregar al final. */
class RevisionAppendTest {
    @TempDir
    lateinit var dir: File

    private class Vault(var text: String) : NoteFiles {
        var failWrites = false
        override fun read(note: String) = text.toByteArray()
        override fun open(note: String) = object : NoteHandle {
            override fun read() = text.toByteArray()
            override fun write(at: Int, bytes: ByteArray) {
                if (failWrites) {
                    // Sin espacio para crecer: se pisa lo que ya había y ahí se queda.
                    val old = text.toByteArray()
                    text = String((old.copyOf(at) + bytes).copyOf(old.size))
                    throw IOException("ENOSPC")
                }
                val old = text.toByteArray()
                text = String(old.copyOf(maxOf(old.size, at + bytes.size)).also { bytes.copyInto(it, at) })
            }
            override fun truncate(size: Int) { text = String(text.toByteArray().copyOf(size)) }
            override fun sync() {}
            override fun close() {}
        }
    }

    private class Memory : AppendDrafts {
        val texts = HashMap<String, String>()
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) { if (text.isEmpty()) texts.remove(note) else texts[note] = text }
    }

    private val appends = Memory()

    @Test
    fun `S6 dos pantallas con la misma nota, lo que se iba a agregar no se borra`() {
        // Inicio tiene la nota abierta, solo para leer.
        val home = AppendState("nota", appends)
        // En la búsqueda se escribe algo para agregarle, y Atrás lo deja «de borrador en esa nota».
        val search = AppendState("nota", appends)
        search.field = TextFieldValue("algo que agregar")
        search.keep()
        assertEquals("algo que agregar", appends.load("nota"))
        // Inicio pasa a segundo plano, o se sale de la nota.
        home.keep()
        assertEquals("algo que agregar", appends.load("nota"))
    }

    @Test
    fun `S7 dos pantallas con la misma nota, lo ya agregado no se agrega otra vez`() {
        val vault = Vault("a\n")
        val appender = NoteAppender(NoteWriter(vault, FileEditJournal(File(dir, "ediciones"))), appends)
        val home = AppendState("nota", appends)
        home.field = TextFieldValue("pendiente")
        home.keep()
        val search = AppendState("nota", appends)
        assertEquals(AppendResult.Saved, appender.append("nota", search.field.text))
        // Inicio todavía lo enseña sin guardar: al salir vuelve como borrador.
        home.keep()
        assertEquals("a\npendiente\n" to "", vault.text to appends.load("nota"))
    }
}
