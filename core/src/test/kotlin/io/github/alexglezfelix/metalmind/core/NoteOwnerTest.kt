package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Varias pantallas y un borrador por nota; y que nada se olvide sin comprobar dónde quedó. */
class NoteOwnerTest {
    @TempDir
    lateinit var dir: File

    private val appends = object : AppendDrafts {
        override fun load(note: String) = ""
        override fun save(note: String, text: String) = Unit
    }
    private val drafts get() = FileNoteDrafts(File(dir, "borradores"))
    private val journal get() = FileEditJournal(File(dir, "ediciones"))

    private fun editing(disk: Disk, drafts: NoteDrafts = this.drafts, journal: EditJournal = this.journal): NoteEditing =
        NoteWriter(disk, journal).let { NoteEditing(it, drafts, NoteAppender(it, appends)) }

    private fun clean() = dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    private fun open(editing: NoteEditing) = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE)).draft
    private fun NoteDraft.typed(text: String) = NoteDraft(note, base, text, cursor, ask, version)

    private val whole = "a\nb\nimportante\n"
    private val longer = "un renglón nuevo y largo\n$whole"

    @Test
    fun `H1, con el disco lleno por tamaño, la nota sigue entera y descartar no la cambia`() {
        for (capacity in whole.toByteArray().size until longer.toByteArray().size) {
            clean()
            val disk = Disk().apply {
                text = whole
                this.capacity = capacity
            }
            val editing = editing(disk)
            val result = assertIs<EditorResult.NotSaved>(editing.save(open(editing).typed(longer)))
            assertTrue(result.kept)
            assertEquals(whole, disk.text)
            assertEquals(longer, editing.draft(NOTE)?.text)
            editing.discard(NOTE)
            editing(disk).recover { true }
            assertEquals(whole, disk.text)
            assertNull(editing(disk).draft(NOTE))
        }
    }

    @Test
    fun `H1, una nota ya mutilada vuelve a estar entera al descartar, y si no se puede no se olvida nada`() {
        // Lo que dejaba una versión anterior de la app: el principio de lo nuevo, encima de lo viejo.
        val cut = longer.take(whole.length)
        val disk = Disk().apply { text = cut }
        journal.put(PendingEdit(NOTE, longer, whole.toByteArray(), longer.toByteArray(), PendingEdit.Kind.Rewrite))
        val editing = editing(disk)
        editing.keep(NoteDraft(NOTE, whole.toByteArray(), longer, 0))
        disk.before = { throw IOException("no responde") }
        assertFailsWith<IOException> { editing.discard(NOTE) }
        assertEquals(1, journal.all().size)
        assertEquals(longer, drafts.load(NOTE)?.text)
        disk.before = {}
        editing.discard(NOTE)
        assertEquals(whole, disk.text)
        assertEquals(0, journal.all().size)
        // O, sin descartar, se completa.
        disk.text = cut
        journal.put(PendingEdit(NOTE, longer, whole.toByteArray(), longer.toByteArray(), PendingEdit.Kind.Rewrite))
        editing(disk).recover { true }
        assertEquals(longer, disk.text)
    }

    @Test
    fun `quien no leyó el último borrador no lo pisa`() {
        val disk = Disk().apply { text = "a\nb\nc\n" }
        val editing = editing(disk)
        val one = open(editing)
        val two = open(editing)
        val kept = editing.keep(one.typed("a\nuno\nb\nc\n"))
        assertEquals("a\nuno\nb\nc\n", kept.text)
        // La otra pantalla no lo vio: se suman, y recibe las dos cosas.
        val both = editing.keep(two.typed("a\nb\nc\ndos\n"))
        assertEquals("a\nuno\nb\nc\ndos\n", both.text)
        // Quien sí lo leyó, lo cambia.
        assertEquals("a\nb\n", editing.keep(both.typed("a\nb\n")).text)
        // En el mismo sitio, quedan las dos.
        val clash = editing.keep(one.typed("a\nB de una\nc\n"))
        assertTrue("B de una" in clash.text)
        val more = editing.keep(two.typed("a\nB de otra\nc\n"))
        assertTrue("B de una" in more.text && "B de otra" in more.text, more.text)
    }

    @Test
    fun `guardar desde una pantalla vieja lleva lo de las dos, y descartar solo lo propio`() {
        val disk = Disk().apply { text = "a\nb\nc\n" }
        val editing = editing(disk)
        val one = open(editing)
        val two = open(editing)
        val kept = editing.keep(one.typed("a\nuno\nb\nc\n"))
        // Sin haber visto el borrador, no es suyo para descartarlo.
        editing.discard(NOTE, two.version)
        assertEquals(kept.text, editing.draft(NOTE)?.text)
        assertIs<EditorResult.Saved>(editing.save(two.typed("a\nb\nc\ndos\n")))
        assertEquals("a\nuno\nb\nc\ndos\n", disk.text)
        assertNull(editing.draft(NOTE))
        val last = editing.keep(open(editing).typed("x"))
        editing.discard(NOTE, last.version)
        assertNull(editing.draft(NOTE))
    }

    @Test
    fun `al azar, dos pantallas escribiendo y guardando no pierden ningún renglón`() {
        val random = Random(17)
        repeat(3_000) { round ->
            clean()
            val disk = Disk().apply { text = "a\nb\nc\nd\ne\n" }
            val editing = editing(disk)
            val screens = arrayOf(open(editing), open(editing))
            val written = ArrayList<String>()
            repeat(random.nextInt(2, 10)) { n ->
                val i = random.nextInt(2)
                val lines = screens[i].text.split('\n').toMutableList()
                val line = "p$i-$n"
                lines.add(random.nextInt(lines.size), line)
                written += line
                val draft = screens[i].typed(lines.joinToString("\n"))
                screens[i] = if (random.nextInt(3) > 0) {
                    editing.keep(draft)
                } else {
                    when (val result = editing.save(draft)) {
                        // Como la pantalla: al guardar, parte de la nota; al chocar, del borrador que quedó.
                        is EditorResult.Saved -> NoteDraft(NOTE, result.note, NoteLines.of(result.note)!!.text, 0, version = draft.version)
                        else -> editing.draft(NOTE)!!
                    }
                }
            }
            val left = disk.text!!.split('\n') + editing.draft(NOTE)?.text.orEmpty().split('\n')
            for (line in written) assertTrue(line in left, "ronda $round: falta $line en <${disk.text}> <${editing.draft(NOTE)?.text}>")
        }
    }

    @Test
    fun `sin lugar para nada, lo dice`() {
        val disk = Disk().apply { text = "a\n" }
        val full = object : NoteDrafts by drafts {
            override fun save(draft: NoteDraft) = throw IOException("No space left on device")
        }
        val fullJournal = object : EditJournal by journal {
            override fun put(edit: PendingEdit) = throw IOException("No space left on device")
        }
        val stuck = editing(disk, full, fullJournal)
        assertEquals(EditorResult.NotSaved("No space left on device", kept = false), stuck.save(open(stuck).typed("a\nescrito\n")))
        assertEquals("a\n", disk.text)
        // Solo sin lugar para el borrador, la nota se guarda igual.
        val tight = editing(disk, full)
        assertIs<EditorResult.Saved>(tight.save(open(tight).typed("a\nescrito\n")))
        assertEquals("a\nescrito\n", disk.text)
        // Y si la nota ya no está, no dice que hay borrador.
        val gone = open(tight)
        disk.text = null
        assertEquals(false, assertIs<EditorResult.NotSaved>(tight.save(gone.typed("x"))).kept)
    }

    @Test
    fun `Separar lleva lo escrito después, venga del campo o del borrador`() {
        for (fromDraft in listOf(true, false)) {
            clean()
            val disk = Disk().apply { text = "a\nb\nC\n" }
            val editing = editing(disk)
            val saved = assertIs<EditorResult.Saved>(editing.save(NoteDraft(NOTE, "a\nb\nc\n".toByteArray(), "A\nb\nc\n", 0)))
            val later = "A\nen medio\nb\nC\ndespués\n"
            if (fromDraft) editing.keep(NoteDraft(NOTE, saved.note, later, 0))
            assertTrue(editing.undo(assertNotNull(saved.joined), if (fromDraft) null else later))
            assertEquals("a\nb\nC\n", disk.text)
            val draft = assertNotNull(editing.draft(NOTE))
            assertEquals("A\nen medio\nb\nc\ndespués\n" to true, draft.text to draft.ask)
        }
    }

    @Test
    fun `Separar no pisa el borrador de otra pantalla, ni quita lo que esta no había leído`() {
        val disk = Disk().apply { text = "a\nb\nC\n" }
        val editing = editing(disk)
        val saved = assertIs<EditorResult.Saved>(editing.save(NoteDraft(NOTE, "a\nb\nc\n".toByteArray(), "A\nb\nc\n", 0)))
        // Otra pantalla abre la nota ya mezclada y deja algo.
        editing.keep(open(editing).typed("A\nde otra\nb\nC\n"))
        // La primera siguió escribiendo sobre lo que mandó guardar, sin ver la mezcla.
        assertTrue(editing.undo(assertNotNull(saved.joined), "A\nb\nmás\nc\n", since = "A\nb\nc\n".toByteArray(), version = 1))
        assertEquals("a\nb\nC\n", disk.text)
        val left = assertNotNull(editing.draft(NOTE)).text.split('\n')
        for (line in listOf("A", "de otra", "b", "más", "c")) assertTrue(line in left, "falta $line en $left")
    }

    @Test
    fun `lo mío que ya estaba en la nota no se repite, aunque se siguiera escribiendo`() {
        // Se escribió la nota, la app murió antes de saberlo; otro equipo siguió, y aquí el borrador decía más.
        val disk = Disk().apply { text = "mio\na\nfuera\n" }
        journal.put(PendingEdit(NOTE, "mio\na\n", "a\n".toByteArray(), "mio\na\n".toByteArray(), PendingEdit.Kind.Rewrite))
        editing(disk).keep(NoteDraft(NOTE, "a\n".toByteArray(), "mio, corregido\na\n", 0))
        val editing = editing(disk)
        editing.recover { true }
        assertIs<EditorResult.Saved>(editing.save(open(editing)))
        assertEquals("mio, corregido\na\nfuera\n", disk.text)
    }
}
