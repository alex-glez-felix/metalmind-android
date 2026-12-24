package io.github.alexglezfelix.metalmind

import androidx.compose.ui.text.input.TextFieldValue
import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteWriter
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

/** Varias pantallas con lo que se agrega a una misma nota. */
class AppendStateTest {
    @TempDir
    lateinit var dir: File

    private class Memory : AppendDrafts {
        val texts = HashMap<String, String>()
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) { if (text.isEmpty()) texts.remove(note) else texts[note] = text }
    }

    private val drafts = Memory()
    private val nothing = object : NoteFiles {
        override fun read(note: String): ByteArray? = null
        override fun open(note: String) = null
    }

    private fun AppendState.type(text: String) {
        field = TextFieldValue(text)
    }

    @Test
    fun `Nota de hoy con la nota ya abierta al lado, lo que no se había guardado se ve y no se pisa`() {
        val open = AppendState("nota", drafts)
        // Lo de la captura, que la nota de otro equipo volvió algo por agregar.
        NoteAppender(NoteWriter(nothing, FileEditJournal(File(dir, "ediciones"))), drafts).keep("nota", "escrito en la captura")
        open.keep()
        open.refresh()
        assertEquals("escrito en la captura" to "escrito en la captura", open.field.text to drafts.load("nota"))
    }

    @Test
    fun `dos pantallas que escriben, quedan las dos cosas`() {
        val home = AppendState("nota", drafts)
        val search = AppendState("nota", drafts)
        search.type("de la búsqueda")
        search.keep()
        home.type("de Inicio")
        home.keep()
        assertEquals("de la búsqueda\nde Inicio", drafts.load("nota"))
        assertEquals(drafts.load("nota"), home.field.text)
        search.refresh()
        assertEquals(drafts.load("nota"), search.field.text)
    }

    @Test
    fun `lo que ya agregó otra pantalla deja de verse, y lo escrito después sigue`() {
        val home = AppendState("nota", drafts)
        home.type("pendiente")
        home.keep()
        drafts.save("nota", "") // Otra pantalla lo agregó.
        home.refresh()
        assertEquals("" to false, home.field.text to home.open)
        home.type("pendiente")
        home.keep()
        drafts.save("nota", "")
        home.type("pendiente\ny más")
        home.keep()
        assertEquals("y más" to "y más", home.field.text to drafts.load("nota"))
    }
}
