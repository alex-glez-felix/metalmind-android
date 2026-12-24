package io.github.alexglezfelix.metalmind

import androidx.compose.ui.text.input.TextFieldValue
import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.AppendResult
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.FileNoteDrafts
import io.github.alexglezfelix.metalmind.core.LocalEdit
import io.github.alexglezfelix.metalmind.core.MergeChoice
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteDrafts
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.NoteWriter
import io.github.alexglezfelix.metalmind.core.Rewrite
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.io.TempDir

/** Revisión independiente del editor, con las clases de la pantalla y un vault en memoria. Las que fallan son hallazgos. */
@OptIn(ExperimentalCoroutinesApi::class)
class RevisionSessionTest {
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
    private val drafts by lazy { FileNoteDrafts(File(dir, "borradores")) }

    private fun editing(vault: Vault, drafts: NoteDrafts = this.drafts): NoteEditing {
        val writer = NoteWriter(vault, FileEditJournal(File(dir, "ediciones")))
        return NoteEditing(writer, drafts, NoteAppender(writer, appends))
    }

    private fun open(editing: NoteEditing): EditorSession {
        val opened = assertIs<NoteEditing.Opened.Draft>(editing.open("nota"))
        return EditorSession(editing, opened.draft, opened.unsaved)
    }

    /** Escribir, como lo hace el campo. */
    private fun EditorSession.type(text: String) {
        field.replaceAll(text)
        edited()
    }

    private suspend fun settle() = withContext(Editing.disk) {}

    @BeforeTest
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @Test
    fun `S1 Separar no se lleva lo que se escribió después de juntar`() = runBlocking {
        val vault = Vault("a\nb\nc\n")
        val session = open(editing(vault))
        session.type("A\nb\nc\n")
        vault.text = "a\nb\nC\n"
        val joined = assertNotNull(assertIs<EditorResult.Saved>(session.save()).joined)
        assertEquals("A\nb\nC\n", session.field.text)
        // El aviso con «Separar» dura diez segundos, y mientras tanto se sigue escribiendo.
        session.type("A\nb\nC\nuna idea nueva\n")
        session.keep()
        settle()
        session.undo(joined)
        settle()
        val everywhere = listOf(session.field.text, drafts.load("nota")?.text.orEmpty(), vault.text)
        assertTrue(everywhere.any { "una idea nueva" in it }, "no está en el campo, ni en el borrador, ni en la nota: $everywhere")
    }

    @Test
    fun `S2 resolver un choque olvida la historia de deshacer`() = runBlocking {
        val vault = Vault("uno\ndos\ntres\n")
        val session = open(editing(vault))
        // La pantalla del choque quita el campo: la historia sigue y el texto se cambia sin él.
        session.field.history.edited(4, "dos", "DOS y algo más", 0)
        session.type("uno\nDOS y algo más\ntres\n")
        vault.text = "primero, un párrafo largo que llegó de la computadora\nuno\nDos.\ntres\n"
        val conflict = assertIs<EditorResult.Conflict>(session.save())
        val answers = Rewrite.Answers(NoteVersion.of(conflict.theirs), conflict.merged.conflicts.map { MergeChoice.Both })
        assertIs<EditorResult.Saved>(session.save(answers))
        val shown = session.field.text
        assertEquals(vault.text, shown)
        // Lo que haría el botón de deshacer con el campo otra vez en pantalla.
        val undone = session.field.history.undo().fold(shown) { text, edit: LocalEdit -> text.replaceRange(edit.start, edit.end, edit.text) }
        assertEquals(shown, undone, "deshacer cambió renglones que no eran suyos")
    }

    @Test
    fun `S3 sin espacio, salir no pierde lo escrito`() = runBlocking {
        val vault = Vault("a\n")
        // Ni el borrador ni la anotación caben.
        val full = object : NoteDrafts by drafts {
            override fun save(draft: NoteDraft) = throw IOException("No space left on device")
        }
        val session = open(editing(vault, full))
        session.type("a\nmedia hora de escribir\n")
        session.keep()
        settle()
        // leave(): con cualquier resultado que no sea un choque, cierra el editor.
        val result = session.save()
        val closes = result !is EditorResult.Conflict
        assertTrue(!closes || "media hora" in vault.text || drafts.load("nota") != null, "$result cierra el editor diciendo «lo que escribiste sigue en borrador», y no hay borrador")
    }

    @Test
    fun `S4 deshacer a mano tras un guardado cortado no deja la nota mutilada`() = runBlocking {
        val before = "a\nb\nimportante\n"
        val vault = Vault(before)
        val session = open(editing(vault))
        session.type("un renglón nuevo y largo\n$before")
        vault.failWrites = true
        assertIs<EditorResult.NotSaved>(session.save())
        // Dice que no se guardó: se quita lo escrito y se sale.
        session.type(before)
        vault.failWrites = false
        session.save()
        editing(vault).recover { true }
        assertEquals(before, vault.text)
    }

    @Test
    fun `S5 dos pantallas con la misma nota, el borrador de una no pisa el de la otra`() = runBlocking {
        val vault = Vault("a\nb\nc\n")
        val editing = editing(vault)
        // Inicio, con la nota en el editor y nada que guardar.
        val home = open(editing)
        // Encima, desde el widget y la búsqueda, la misma nota: choca al salir y se deja para después.
        val search = open(editing)
        search.type("a\nun párrafo escrito en la búsqueda\nc\n")
        vault.text = "a\nB\nc\n"
        assertIs<EditorResult.Conflict>(search.save())
        // De vuelta en Inicio, una letra.
        home.type("a\nb\nc\nx")
        home.keep()
        settle()
        val left = listOf(drafts.load("nota")?.text.orEmpty(), vault.text)
        assertTrue(left.any { "un párrafo escrito en la búsqueda" in it }, "$left")
    }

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
