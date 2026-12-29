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

class NoteEditingTest {
    @TempDir
    lateinit var dir: File

    private class Memory : AppendDrafts {
        val texts = HashMap<String, String>()
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) {
            if (text.isEmpty()) texts.remove(note) else texts[note] = text
        }
    }

    /** Los borradores de verdad, que también se cortan antes y después de cada cambio. */
    private class CutDrafts(private val files: FileNoteDrafts, private val disk: Disk) : NoteDrafts by files {
        private fun cut(change: () -> Unit) {
            disk.before(disk.steps++)
            change()
            disk.before(disk.steps++)
        }

        override fun save(draft: NoteDraft) = cut { files.save(draft) }
        override fun remove(note: String) = cut { files.remove(note) }
    }

    private val appends = Memory()
    private val drafts get() = FileNoteDrafts(File(dir, "borradores"))

    private fun editing(disk: Disk): NoteEditing {
        val writer = NoteWriter(disk, CutJournal(File(dir, "ediciones"), disk))
        return NoteEditing(writer, CutDrafts(drafts, disk), NoteAppender(writer, appends))
    }

    private fun clean() = dir.listFiles().orEmpty().forEach { it.deleteRecursively() }

    private fun draft(base: String, text: String, ask: Boolean = false) = NoteDraft(NOTE, base.toByteArray(), text, 0, ask)

    @Test
    fun `sabe si a la nota le falta algo de lo escrito`() {
        val disk = Disk().apply { text = "a\n" }
        val editing = editing(disk)
        assertNull(editing.unsaved(NOTE))
        editing.keep(draft("a\n", "a\nb\n"))
        assertEquals(NoteEditing.Unsaved.InEditor, editing.unsaved(NOTE))
        editing.discard(NOTE)
        assertNull(editing.unsaved(NOTE))
        appends.save(NOTE, "por agregar")
        assertEquals(NoteEditing.Unsaved.ToAppend, editing.unsaved(NOTE))
        assertEquals("a\n", disk.text)
    }

    @Test
    fun `lo que se cortó a la mitad se termina antes de saber si falta algo`() {
        val disk = Disk().apply { text = "a\n" }
        editing(disk).keep(draft("a\n", "a\nbcdef\n"))
        // Muere con la nota a medio escribir.
        disk.before = { if (disk.text == "a\nbc") throw Killed() }
        assertFailsWith<Killed> { editing(disk).let { it.save(it.draft(NOTE)!!) } }
        disk.before = {}
        assertNull(editing(disk).unsaved(NOTE))
        assertEquals("a\nbcdef\n", disk.text)
    }

    @Test
    fun `guarda lo escrito y olvida el borrador`() {
        val disk = Disk().apply { text = "a\r\nb\r\n" }
        val editing = editing(disk)
        val open = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE)).draft
        assertEquals("a\nb\n", open.text)
        val saved = assertIs<EditorResult.Saved>(editing.save(NoteDraft(NOTE, open.base, "a\nx\nb\n", 3)))
        assertNull(saved.joined)
        assertEquals("a\r\nx\r\nb\r\n", disk.text)
        assertEquals(emptySet(), drafts.notes())
    }

    @Test
    fun `junta lo que llegó mientras tanto, y se puede deshacer`() {
        val disk = Disk().apply { text = "a\nb\nC\n" }
        val editing = editing(disk)
        val saved = assertIs<EditorResult.Saved>(editing.save(draft("a\nb\nc\n", "A\nb\nc\n")))
        assertEquals("A\nb\nC\n", disk.text)
        assertTrue(editing.undo(assertNotNull(saved.joined)))
        assertEquals("a\nb\nC\n", disk.text)
        val again = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE)).draft
        assertEquals("A\nb\nc\n" to true, again.text to again.ask)
        // Ahora pregunta por cada cambio.
        val asked = assertIs<EditorResult.Conflict>(editing.save(again))
        assertEquals(2, asked.merged.conflicts.size)
        assertEquals("a\nb\nC\n", disk.text)
        val answers = Rewrite.Answers(NoteVersion.of(asked.theirs), listOf(MergeChoice.Mine, MergeChoice.Theirs))
        assertIs<EditorResult.Saved>(editing.save(again, answers))
        assertEquals("A\nb\nC\n", disk.text)
    }

    @Test
    fun `deshacer no toca una nota que ya es otra`() {
        val disk = Disk().apply { text = "a\nb\nC\n" }
        val editing = editing(disk)
        val joined = assertNotNull(assertIs<EditorResult.Saved>(editing.save(draft("a\nb\nc\n", "A\nb\nc\n"))).joined)
        disk.text = "otra cosa"
        assertTrue(!editing.undo(joined))
        assertEquals("otra cosa" to emptySet(), disk.text to drafts.notes())
    }

    @Test
    fun `un choque no escribe, y las respuestas solo valen para esa nota`() {
        val disk = Disk().apply { text = "a\nY\nc\n" }
        val editing = editing(disk)
        val mine = draft("a\nb\nc\n", "a\nX\nc\n")
        val conflict = assertIs<EditorResult.Conflict>(editing.save(mine))
        assertEquals("a\nY\nc\n" to setOf(NOTE), disk.text to drafts.notes())
        val both = Rewrite.Answers(NoteVersion.of(conflict.theirs), listOf(MergeChoice.Both))
        disk.text = "a\nZ\nc\n"
        assertEquals("Z", assertIs<EditorResult.Conflict>(editing.save(mine, both)).merged.conflicts.single().theirs.single())
        disk.text = "a\nY\nc\n"
        assertIs<EditorResult.Saved>(editing.save(mine, both))
        assertEquals("a\nX\nY\nc\n" to emptySet(), disk.text to drafts.notes())
    }

    @Test
    fun `lo que no se puede, con lo escrito a salvo`() {
        val disk = Disk()
        val editing = editing(disk)
        assertNull(editing.open(NOTE))
        assertEquals(EditorResult.Gone, editing.save(draft("a", "b")))
        assertNull(disk.text)
        assertEquals("b", assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE)).draft.text)
        editing.discard(NOTE)
        assertNull(editing.open(NOTE))
    }

    /** Lo escrito y lo de fuera, una vez cada cosa. */
    private fun check(text: String?, at: Int, vararg lines: String) {
        for (line in lines) assertEquals(1, text!!.split('\n').count { it == line }, "corte $at: $line en <$text>")
    }

    @Test
    fun `si muere en cualquier paso, y después se sigue escribiendo, nada falta ni se repite`() {
        val base = "a\nb\nc\nd\ne\n"
        val typed = "a\nmio\nb\nc\nd\ne\n"
        for (arrived in listOf(base, base + "fuera\n", "a\nb\nd\ne\n")) {
            var at = 0
            while (true) {
                clean()
                val disk = Disk { if (it == at) throw Killed() }.apply { text = arrived }
                // El editor ya lo había dejado de borrador al escribir.
                drafts.save(draft(base, typed))
                val died = runCatching { editing(disk).save(draft(base, typed)) }.exceptionOrNull() is Killed
                if (!died && disk.steps <= at) break
                disk.before = {}
                val later = editing(disk)
                later.recover { true }
                assertEquals(0, File(dir, "ediciones").listFiles().orEmpty().size, "corte $at")
                val open = assertIs<NoteEditing.Opened.Draft>(later.open(NOTE)).draft
                val more = NoteDraft(NOTE, open.base, open.text + "luego\n", 0)
                assertIs<EditorResult.Saved>(later.save(more), "corte $at")
                check(disk.text, at, "a", "mio", "b", "d", "e", "luego", *(if ("fuera" in arrived) arrayOf("fuera") else emptyArray()))
                assertEquals("c" in arrived, "c" in disk.text!!.split('\n'), "corte $at: <${disk.text}>")
                assertEquals(emptySet(), drafts.notes())
                at++
            }
            assertTrue(at > 15, "$at cortes")
        }
    }

    @Test
    fun `si falla el disco en cualquier paso, volver a guardar lo arregla`() {
        var at = 0
        while (true) {
            clean()
            val disk = Disk { if (it == at) throw IOException("disco") }.apply { text = "a\nb\nc\nfuera\n" }
            val editing = editing(disk)
            val first = editing.save(draft("a\nb\nc\n", "a\nmio\nb\nc\n"))
            val reached = disk.steps > at
            disk.before = {}
            // La misma pantalla sigue abierta, y se escribió más.
            val more = draft("a\nb\nc\n", "a\nmio\nmas\nb\nc\n").let { if (first is EditorResult.Saved) it.after("a\nmio\nb\nc\n") else it }
            assertIs<EditorResult.Saved>(editing.save(more), "corte $at")
            if (!reached) break
            check(disk.text, at, "a", "mio", "mas", "b", "c", "fuera")
            at++
        }
        assertTrue(at > 15)
    }

    @Test
    fun `si la reemplazan en cualquier paso, queda lo de los dos o un borrador`() {
        var at = 0
        while (true) {
            clean()
            val disk = Disk().apply { text = "a\nb\nc\n" }
            disk.before = { if (it == at) disk.text = "a\nb\nc\nfuera\n" }
            val editing = editing(disk)
            val result = editing.save(draft("a\nb\nc\n", "a\nmio\nb\nc\n"))
            val closed = disk.closedAt
            val reached = disk.steps > at
            disk.before = {}
            if (!reached) break
            check(disk.text, at, "fuera")
            // Comprobada ya la nota, reemplazarla es cosa de quien la reemplaza.
            if (result !is EditorResult.Saved || at < closed) {
                if ("mio" !in disk.text!!) assertEquals(setOf(NOTE), drafts.notes(), "corte $at: $result")
            }
            at++
        }
    }

    @Test
    fun `deshacer, cortado en cualquier paso, no pierde nada`() {
        var at = 0
        while (true) {
            clean()
            val disk = Disk().apply { text = "a\nb\nc\nfuera\n" }
            val joined = assertNotNull(assertIs<EditorResult.Saved>(editing(disk).save(draft("a\nb\nc\n", "a\nmio\nb\nc\n"))).joined)
            val from = disk.steps
            disk.before = { if (it == from + at) throw Killed() }
            runCatching { editing(disk).undo(joined) }
            val reached = disk.steps > from + at
            disk.before = {}
            val later = editing(disk)
            later.recover { true }
            check(disk.text, at, "a", "b", "c", "fuera")
            val draft = drafts.load(NOTE)
            assertTrue("mio" in disk.text!! || draft != null && "mio" in draft.text && draft.ask, "corte $at: <${disk.text}>")
            if (draft != null) assertEquals("a\nb\nc\n", String(draft.base))
            if (!reached) break
            at++
        }
    }

    @Test
    fun `lo que se estaba agregando a la misma nota no se pierde ni se repite`() {
        for (done in listOf(true, false)) {
            clean()
            val disk = Disk().apply { text = if (done) "a\nagregado\n" else "a\n" }
            appends.save(NOTE, "agregado")
            FileEditJournal(File(dir, "ediciones")).put(PendingEdit(NOTE, "agregado", "a\n".toByteArray(), "a\nagregado\n".toByteArray()))
            assertIs<EditorResult.Saved>(editing(disk).save(draft("a\n", "A\n\nfin\n".replace("A", "a"))))
            check(disk.text, 0, "a", "fin")
            assertEquals(if (done) "" else "agregado", appends.load(NOTE))
            assertEquals(done, "agregado" in disk.text!!)
        }
    }

    @Test
    fun `los borradores en disco`() {
        val random = Random(3)
        val base = random.nextBytes(5000)
        drafts.save(NoteDraft("content://ñ/1", base, "téxto\n😀", 4, ask = true))
        drafts.save(NoteDraft("content://ñ/2", ByteArray(0), "", 0))
        val read = assertNotNull(drafts.load("content://ñ/1"))
        assertTrue(base.contentEquals(read.base))
        assertEquals(listOf("téxto\n😀", 4, true), listOf(read.text, read.cursor, read.ask))
        assertEquals(setOf("content://ñ/1", "content://ñ/2"), drafts.notes())
        // Uno roto no estorba.
        val file = File(dir, "borradores").listFiles()!!.maxBy { it.length() }
        file.writeBytes(file.readBytes().copyOf(200))
        assertNull(drafts.load("content://ñ/1"))
        drafts.remove("content://ñ/2")
        assertNull(drafts.load("content://ñ/2"))
    }
}
