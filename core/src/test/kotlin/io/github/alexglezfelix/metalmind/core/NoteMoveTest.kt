package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Se elige otra carpeta que tiene las mismas notas, con otra dirección: lo que estaba sin guardar las sigue. */
class NoteMoveTest {
    @TempDir
    lateinit var dir: File

    private val texts = HashMap<String, String>()
    private val appends = object : AppendDrafts {
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) {
            if (text.isEmpty()) texts.remove(note) else texts[note] = text
        }
    }
    private val journal by lazy { FileEditJournal(File(dir, "ediciones")) }
    private val drafts by lazy { FileNoteDrafts(File(dir, "borradores")) }

    private fun editing(disk: Disk) = NoteWriter(disk, journal).let { NoteEditing(it, drafts, NoteAppender(it, appends)) }

    @Test
    fun `lo escrito, lo que se iba a agregar y lo que quedó a medias pasan a la dirección nueva`() {
        val editing = editing(Disk().apply { text = "a\n" })
        editing.keep(NoteDraft(OLD, "a\n".toByteArray(), "a\nescrito\n", 3, ask = true))
        texts[OLD] = "por agregar"
        journal.put(PendingEdit(OLD, "a\nescrito\n", "a\n".toByteArray(), "a\nescrito\n".toByteArray(), PendingEdit.Kind.Rewrite))
        editing.move(OLD, NOTE)
        val draft = assertNotNull(editing.draft(NOTE))
        assertEquals("a\nescrito\n" to true, draft.text to draft.ask)
        assertNull(editing.draft(OLD))
        assertEquals(mapOf(NOTE to "por agregar"), texts)
        assertEquals(listOf(NOTE), journal.all().map { it.note })
        // Y se sigue desde ahí.
        // Se había separado una mezcla: también allá pregunta.
        val conflict = assertIs<EditorResult.Conflict>(editing.save(draft))
        val answers = Rewrite.Answers(NoteVersion.of(conflict.theirs), conflict.merged.conflicts.map { MergeChoice.Mine })
        assertIs<EditorResult.Saved>(editing.save(draft, answers))
        assertNull(editing.draft(NOTE))
    }

    @Test
    fun `si en la nueva ya había algo escrito, quedan las dos cosas`() {
        val editing = editing(Disk().apply { text = "a\nb\n" })
        editing.keep(NoteDraft(OLD, "a\nb\n".toByteArray(), "a\nuno\nb\n", 0))
        editing.keep(NoteDraft(NOTE, "a\nb\n".toByteArray(), "a\nb\ndos\n", 0))
        texts[OLD] = "tres"
        texts[NOTE] = "cuatro"
        editing.move(OLD, NOTE)
        assertEquals("a\nuno\nb\ndos\n", editing.draft(NOTE)?.text)
        assertEquals("cuatro\ntres", texts[NOTE])
    }

    @Test
    fun `si el cambio de carpeta se cortó a la mitad, lo que ya se guardó no se repite`() {
        val disk = Disk().apply { text = "a\n" }
        val editing = editing(disk)
        val written = NoteDraft(OLD, "a\n".toByteArray(), "a\nescrito\n", 0)
        editing.keep(written)
        editing.move(OLD, NOTE)
        assertIs<EditorResult.Saved>(editing.save(assertNotNull(editing.draft(NOTE))))
        // El de la dirección de antes no se pudo borrar aquella vez.
        editing.keep(written)
        editing.move(OLD, NOTE)
        assertNull(editing.draft(OLD))
        assertNull(editing.draft(NOTE))
        assertEquals("a\nescrito\n", disk.text)
    }

    @Test
    fun `si no se pudo traer lo anotado, la nota no se abre ni se toca hasta lograrlo`() {
        // Se cerró al separar una mezcla: la nota está a medias, y lo anotado es de la dirección de antes.
        val merged = "x\na\nmio\n"
        val theirs = "x\na\n"
        val disk = Disk().apply { text = "x\na\nmi" }
        var stuck = true
        val tight = object : EditJournal by journal {
            override fun put(edit: PendingEdit) = if (stuck) throw IOException("EIO") else journal.put(edit)
        }
        journal.put(PendingEdit(OLD, "", merged.toByteArray(), theirs.toByteArray(), PendingEdit.Kind.Restore))
        drafts.save(NoteDraft(OLD, "a\n".toByteArray(), "a\nmio\n", 0, ask = true, version = 1))
        val writer = NoteWriter(disk, tight)
        val appender = NoteAppender(writer, appends)
        val editing = NoteEditing(writer, drafts, appender)
        assertFailsWith<IOException> { editing.move(OLD, NOTE) }
        assertFailsWith<IOException> { editing.open(NOTE) }
        assertIs<AppendResult.NotSaved>(appender.append(NOTE, "algo"))
        assertEquals("x\na\nmi", disk.text)
        stuck = false
        val open = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE))
        assertEquals("a\nmio\n" to true, open.draft.text to open.draft.ask)
        assertEquals(theirs, disk.text)
        assertEquals(emptyList(), journal.all())
        assertNull(editing.draft(OLD))
    }

    @Test
    fun `guardar aparte puede fallar con lo que lance el proveedor, no solo con IOException`() {
        // Quien lo llame tiene que atraparlo: en la app, `access` lo vuelve IOException.
        val folder = object : NoteFolder {
            override fun names() = throw SecurityException("sin permiso")
            override fun create(name: String, content: String) = true
        }
        assertFailsWith<SecurityException> { Capture.save(folder, "algo", LocalDateTime.now(), "nota") }
        assertTrue(texts.isEmpty())
    }

    private companion object {
        const val OLD = "carpeta de antes/nota.md"
    }
}
