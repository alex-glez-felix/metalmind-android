package io.github.alexglezfelix.metalmind

import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.EditJournal
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.FileNoteDrafts
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteDrafts
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import io.github.alexglezfelix.metalmind.core.NoteWriter
import io.github.alexglezfelix.metalmind.core.PendingEdit
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.jupiter.api.io.TempDir

/** La sesión del editor: lo escrito está en la nota, en un borrador o, si no cupo, sigue en la pantalla. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorSessionTest {
    @TempDir
    lateinit var dir: File

    /** Una nota en memoria; [writing] corre a media escritura. */
    private class Vault(var text: String) : NoteFiles {
        var writing: () -> Unit = {}
        override fun read(note: String) = text.toByteArray()
        override fun open(note: String) = object : NoteHandle {
            override fun read() = text.toByteArray()
            override fun write(at: Int, bytes: ByteArray) {
                val run = writing
                writing = {}
                run()
                val old = text.toByteArray()
                text = String(old.copyOf(maxOf(old.size, at + bytes.size)).also { bytes.copyInto(it, at) })
            }
            override fun truncate(size: Int) { text = String(text.toByteArray().copyOf(size)) }
            override fun sync() = Unit
            override fun close() = Unit
        }
    }

    private val appends = object : AppendDrafts {
        override fun load(note: String) = ""
        override fun save(note: String, text: String) = Unit
    }
    private val drafts by lazy { FileNoteDrafts(File(dir, "borradores")) }
    private val journal by lazy { FileEditJournal(File(dir, "ediciones")) }

    private fun editing(vault: Vault, drafts: NoteDrafts = this.drafts, journal: EditJournal = this.journal): NoteEditing =
        NoteWriter(vault, journal).let { NoteEditing(it, drafts, NoteAppender(it, appends)) }

    private fun open(editing: NoteEditing): EditorSession =
        assertIs<NoteEditing.Opened.Draft>(editing.open("nota")).let { EditorSession(editing, it.draft, it.unsaved) }

    private fun EditorSession.type(text: String) {
        field.replaceAll(text)
        edited()
    }

    /** Varias vueltas: cada cosa espera a que termine la anterior. `withContext` solo no cede el hilo si el disco acaba antes. */
    private suspend fun settle() = repeat(8) {
        yield()
        withContext(Editing.disk) {}
    }

    // Un solo hilo, como el de la app.
    private val main = Executors.newSingleThreadExecutor()

    @BeforeTest
    fun main() = Dispatchers.setMain(main.asCoroutineDispatcher())

    @AfterTest
    fun stop() = main.shutdown().also { Dispatchers.resetMain() }

    private fun onMain(test: suspend () -> Unit) = runBlocking(Dispatchers.Main) { test() }

    @Test
    fun `sin lugar ni para el borrador ni para la nota, sigue en la pantalla y la sesión no se suelta`() = onMain {
        val vault = Vault("a\n")
        var full = true
        val tightDrafts = object : NoteDrafts by drafts {
            override fun save(draft: NoteDraft) = if (full) throw IOException("No space left on device") else drafts.save(draft)
        }
        val tightJournal = object : EditJournal by journal {
            override fun put(edit: PendingEdit) = if (full) throw IOException("No space left on device") else journal.put(edit)
        }
        val session = open(editing(vault, tightDrafts, tightJournal))
        session.type("a\nmedia hora\n")
        session.keep()
        settle()
        assertTrue(session.onlyHere)
        assertFalse(assertIs<EditorResult.NotSaved>(session.save()).kept)
        assertTrue(session.onlyHere)
        assertEquals("a\nmedia hora\n", session.field.text)
        // Se quitó la pantalla: quien vuelva a la nota la encuentra igual.
        Editing.hold(session)
        Editing.release(session)
        assertSame(session, Editing.session("nota"))
        full = false
        assertIs<EditorResult.Saved>(session.save())
        assertEquals("a\nmedia hora\n", vault.text)
        assertFalse(session.onlyHere)
        Editing.release(session)
        assertNull(Editing.session("nota"))
    }

    @Test
    fun `una sesión con dueño no se suelta`() {
        val session = open(editing(Vault("a\n")))
        session.owner = this
        Editing.hold(session)
        Editing.release(session)
        assertSame(session, Editing.session("nota"))
        session.owner = null
        Editing.release(session)
        assertNull(Editing.session("nota"))
    }

    @Test
    fun `lo escrito mientras se guardaba queda de borrador y se guarda después`() = onMain {
        val vault = Vault("a\nb\n")
        val session = open(editing(vault))
        session.type("a\nuno\nb\n")
        vault.writing = { session.type("a\nuno\nb\ndos\n") }
        assertIs<EditorResult.Saved>(session.save())
        settle()
        assertEquals("a\nuno\nb\n", vault.text)
        assertEquals("a\nuno\nb\ndos\n", session.field.text)
        assertEquals("a\nuno\nb\ndos\n", drafts.load("nota")?.text)
        assertTrue(session.dirty)
        assertFalse(session.onlyHere)
        assertIs<EditorResult.Saved>(session.save())
        assertEquals("a\nuno\nb\ndos\n", vault.text)
        assertNull(drafts.load("nota"))
        assertFalse(session.dirty)
    }

    @Test
    fun `lo que se quitó mientras se guardaba no vuelve`() = onMain {
        val vault = Vault("a\nb\n")
        val session = open(editing(vault))
        session.type("a\nuno\nb\n")
        vault.writing = { session.type("a\nb\n") }
        session.save()
        assertEquals("a\nb\n", session.field.text)
        session.save()
        assertEquals("a\nb\n", vault.text)
    }

    @Test
    fun `tras Separar, la próxima vez pregunta, y la nota sigue como llegó`() = onMain {
        val vault = Vault("a\nb\nc\n")
        val session = open(editing(vault))
        session.type("A\nb\nc\n")
        vault.text = "a\nb\nC\n"
        val joined = assertNotNull(assertIs<EditorResult.Saved>(session.save()).joined)
        assertTrue(session.undo(joined))
        assertEquals("a\nb\nC\n", vault.text)
        assertEquals("A\nb\nc\n", session.field.text)
        assertTrue(session.dirty)
        assertFalse(session.onlyHere)
        assertIs<EditorResult.Conflict>(session.save())
        assertEquals("a\nb\nC\n", vault.text)
    }

    @Test
    fun `al azar, dos sesiones, otro equipo y mezclas que se separan no pierden ningún renglón`() = onMain {
        val random = Random(23)
        repeat(1_000) { round ->
            dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
            val vault = Vault("a\nb\nc\nd\ne\n")
            val editing = editing(vault)
            val sessions = listOf(open(editing), open(editing))
            val written = ArrayList<String>()
            val log = ArrayList<String>()
            fun String.plusLine(line: String) = split('\n').toMutableList().also { it.add(random.nextInt(it.size), line) }.joinToString("\n")
            repeat(random.nextInt(2, 12)) { n ->
                val session = sessions.random(random)
                val what = random.nextInt(6)
                log += "${sessions.indexOf(session)}:$what"
                when (what) {
                    0, 1 -> session.type(session.field.text.plusLine("p$n").also { written += "p$n" })
                    2 -> vault.text = vault.text.plusLine("x$n").also { written += "x$n" }
                    3 -> session.keep()
                    else -> {
                        if (random.nextBoolean()) vault.writing = { session.type(session.field.text.plusLine("m$n")); written += "m$n" }
                        val joined = (session.save() as? EditorResult.Saved)?.joined
                        vault.writing = {}
                        if (joined != null && random.nextBoolean()) session.undo(joined)
                    }
                }
            }
            sessions.forEach { it.keep() }
            settle()
            assertFalse(sessions.any { it.onlyHere }, "ronda $round: <${vault.text}> <${drafts.load("nota")?.text}> ${sessions.map { it.onlyHere to it.field.text }} $log")
            val left = vault.text.split('\n') + drafts.load("nota")?.text.orEmpty().split('\n')
            for (line in written) assertTrue(line in left, "ronda $round: falta $line en <${vault.text}> <${drafts.load("nota")?.text}> $log")
        }
    }
}
