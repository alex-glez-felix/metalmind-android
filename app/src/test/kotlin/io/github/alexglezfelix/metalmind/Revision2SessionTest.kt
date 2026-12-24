package io.github.alexglezfelix.metalmind

import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.EditJournal
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.FileNoteDrafts
import io.github.alexglezfelix.metalmind.core.MergeChoice
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteDrafts
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.NoteWriter
import io.github.alexglezfelix.metalmind.core.PendingEdit
import io.github.alexglezfelix.metalmind.core.Rewrite
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

/** Segunda revisión independiente, con la sesión de verdad. Las que fallan son hallazgos. */
@OptIn(ExperimentalCoroutinesApi::class)
class Revision2SessionTest {
    @TempDir
    lateinit var dir: File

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

    /** Lo guardado en la app; con [full], ya no cabe nada nuevo. Borrar siempre se puede. */
    private var full = false
    private var hiccup: () -> Boolean = { false }
    private val drafts by lazy {
        val files = FileNoteDrafts(File(dir, "borradores"))
        object : NoteDrafts by files {
            override fun save(draft: NoteDraft) = if (full || hiccup()) throw IOException("No space left on device") else files.save(draft)
        }
    }
    private val journal by lazy {
        val files = FileEditJournal(File(dir, "ediciones"))
        object : EditJournal by files {
            override fun put(edit: PendingEdit) = if (full || hiccup()) throw IOException("No space left on device") else files.put(edit)
        }
    }

    private fun editing(vault: Vault) = NoteWriter(vault, journal).let { NoteEditing(it, drafts, NoteAppender(it, appends)) }
    private fun open(editing: NoteEditing) = assertIs<NoteEditing.Opened.Draft>(editing.open("nota")).let { EditorSession(editing, it.draft, it.unsaved) }
    private fun EditorSession.type(text: String) {
        field.replaceAll(text)
        edited()
    }
    private suspend fun settle() = repeat(8) {
        yield()
        withContext(Editing.disk) {}
    }

    private val main = Executors.newSingleThreadExecutor()

    @BeforeTest
    fun main() = Dispatchers.setMain(main.asCoroutineDispatcher())

    @AfterTest
    fun stop() = main.shutdown().also { Dispatchers.resetMain() }

    private fun onMain(test: suspend () -> Unit) = runBlocking(Dispatchers.Main) { test() }

    @Test
    fun `S8 si se acaba el espacio con un borrador de antes, lo último no se cambia por él`() = onMain {
        val vault = Vault("a\n")
        val session = open(editing(vault))
        session.type("a\nprimer párrafo\n")
        session.keep()
        settle()
        assertEquals("a\nprimer párrafo\n", drafts.load("nota")?.text)
        // Se llena, y se sigue escribiendo.
        full = true
        session.type("a\nprimer párrafo\nsegundo párrafo, media hora\n")
        session.keep()
        settle()
        assertTrue(session.onlyHere)
        // Atrás, ✓ o salir de la app.
        session.save()
        assertEquals("a\nprimer párrafo\nsegundo párrafo, media hora\n", session.field.text)
        assertTrue(session.onlyHere, "el editor se cerraría")
    }

    @Test
    fun `N3 sin espacio y con un choque, lo último sigue en la pantalla y no se cierra`() = onMain {
        val vault = Vault("a\nb\nc\n")
        val session = open(editing(vault))
        session.type("a\nprimero\nc\n")
        session.keep()
        settle()
        full = true
        session.type("a\nprimero y segundo\nc\n")
        vault.text = "a\nB\nc\n"
        assertIs<EditorResult.Conflict>(session.save())
        assertEquals("a\nprimero y segundo\nc\n", session.field.text)
        assertTrue(session.onlyHere, "el editor se cerraría")
        // Con espacio otra vez, queda.
        full = false
        session.keep()
        settle()
        assertEquals("a\nprimero y segundo\nc\n", drafts.load("nota")?.text)
    }

    @Test
    fun `N4 medio emoji no impide dejar el borrador`() = onMain {
        val session = open(editing(Vault("a\n")))
        session.type("a\nuna idea \uD83D\n")
        session.keep()
        settle()
        assertTrue("una idea" in drafts.load("nota")?.text.orEmpty())
        assertTrue(!session.onlyHere, "dice que no cupo")
    }

    @Test
    fun `al azar, una sesión con espacio que va y viene no pierde lo escrito ni repite`() = onMain {
        val wrong = ArrayList<String>()
        // Con -Pazar=largo, todas: en CI tardaban de más.
        val stories = if (System.getProperty("azar") == "largo") 60_000 else 3_000
        for (seed in 0 until stories) {
            val random = Random(seed)
            File(dir, "borradores").deleteRecursively()
            File(dir, "ediciones").deleteRecursively()
            full = false
            val noSpace = random.nextInt(3) == 0
            hiccup = { noSpace && random.nextInt(3) == 0 }
            val vault = Vault("a\nb\nc\nd\n")
            val editing = editing(vault)
            var session = open(editing)
            val must = LinkedHashSet<String>()
            val log = ArrayList<String>()
            var n = 0
            fun String.plusLine(who: String): String = split('\n').toMutableList().also { l -> val line = "$who${n++}"; must += line; l.add(random.nextInt(l.size), line) }.joinToString("\n")
            repeat(random.nextInt(2, 14)) {
                val what = random.nextInt(7)
                log += "$what <${session.field.text}>"
                when (what) {
                    0, 1 -> session.type(session.field.text.plusLine("m"))
                    2 -> vault.text = vault.text.plusLine("x")
                    3 -> { session.keep(); if (random.nextBoolean()) session.type(session.field.text.plusLine("k")) }
                    4 -> {
                        // Atrás y volver a abrir: solo si no queda nada solo en la pantalla.
                        session.save()
                        if (!session.onlyHere) session = open(editing)
                    }
                    else -> {
                        if (random.nextBoolean()) vault.writing = { session.type(session.field.text.plusLine("w")) }
                        val result = session.save()
                        vault.writing = {}
                        if (result is EditorResult.Conflict && random.nextBoolean()) session.save(Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
                        (result as? EditorResult.Saved)?.joined?.let { if (random.nextInt(3) == 0) session.undo(it) }
                    }
                }
            }
            hiccup = { false }
            settle()
            log += "fin <${session.field.text}> nota <${vault.text}> borrador <${drafts.load("nota")?.text}>"
            var result = session.save()
            if (result is EditorResult.Conflict) result = session.save(Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
            val end = vault.text.split('\n')
            val bad = must.filter { l -> end.count { it == l } != 1 }
            if (bad.isNotEmpty()) wrong += "semilla $seed sinEspacio=$noSpace ${bad.map { l -> l to end.count { it == l } }} quedó <${vault.text}>\n${log.joinToString("\n")}".replace("\n", "⏎")
        }
        println("SESIONES, pierden ${wrong.count { Regex(", 0\\)").containsMatchIn(it.substringBefore(" quedó <")) }}, repiten ${wrong.count { !Regex(", 0\\)").containsMatchIn(it.substringBefore(" quedó <")) }}")
        wrong.filter { !Regex(", 0\\)").containsMatchIn(it.substringBefore(" quedó <")) }.sortedBy { it.length }.take(3).forEach { println("REPITE $it") }
        println("SESIONES $stories, ${wrong.size} mal; sin fallos de espacio ${wrong.count { "sinEspacio=false" in it }}")
        assertEquals(emptyList(), (wrong.filter { "sinEspacio=false" in it }.sortedBy { it.length }.take(3) + wrong.filter { "sinEspacio=true" in it }.sortedBy { it.length }.take(2)), "${wrong.size}")
    }
}
