package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NoteWriterTest {
    @TempDir
    lateinit var dir: File

    /** El proceso murió. No es una [IOException]: nadie la atrapa. */
    private class Killed : Error()

    /**
     * El vault en memoria. Una nota abierta sigue siendo el mismo archivo
     * aunque su nombre pase a otro, como en Linux. [before] corre antes de
     * cada paso, y cada byte escrito es un paso.
     */
    private class Disk(var before: (step: Int) -> Unit = {}) : NoteFiles {
        class Inode(var bytes: ByteArray)

        val names = HashMap<String, Inode>()
        var steps = 0

        /** Cuántos pasos iban al cerrar la nota: reemplazarla hasta aquí tiene que notarse. */
        var closedAt = 0

        var text: String?
            get() = names[NOTE]?.let { String(it.bytes) }
            set(value) {
                if (value == null) names.remove(NOTE) else names[NOTE] = Inode(value.toByteArray())
            }

        private fun step() = before(steps++)

        override fun read(note: String): ByteArray? {
            step()
            return names[note]?.bytes?.copyOf()
        }

        override fun open(note: String): NoteHandle? {
            step()
            val inode = names[note] ?: return null
            return object : NoteHandle {
                override fun read(): ByteArray {
                    step()
                    return inode.bytes.copyOf()
                }

                override fun write(at: Int, bytes: ByteArray) {
                    for ((i, b) in bytes.withIndex()) {
                        step()
                        if (at + i == inode.bytes.size) inode.bytes += b else inode.bytes[at + i] = b
                    }
                }

                override fun truncate(size: Int) {
                    step()
                    inode.bytes = inode.bytes.copyOf(size)
                }

                override fun sync() = step()

                override fun close() {
                    closedAt = steps
                }
            }
        }
    }

    /** Una anotación que también se corta, antes o después de cada cambio. */
    private inner class Journal(private val disk: Disk) : EditJournal {
        private val journal = FileEditJournal(dir)

        private fun cut(change: () -> Unit) {
            disk.before(disk.steps++)
            change()
            disk.before(disk.steps++)
        }

        override fun put(edit: PendingEdit) = cut { journal.put(edit) }
        override fun get(note: String) = journal.get(note)
        override fun all() = journal.all()
        override fun remove(note: String) = cut { journal.remove(note) }
    }

    private fun writer(disk: Disk) = NoteWriter(disk, Journal(disk))

    private fun line(note: String, line: Int, new: String) = NoteEdit.ReplaceLine(NoteVersion.of(note.toByteArray()), line, new)

    private fun applied(note: String, edit: NoteEdit) = String((NoteEditor.apply(note.toByteArray(), edit) as EditResult.Edited).note)

    /** Todas las formas de escribir: crecer, encoger, del mismo largo y borrar el final. */
    private val cases = listOf(
        "uno\ndos\n" to NoteEdit.Append("tres"),
        "sin salto" to NoteEdit.Append("ñandú 😀"),
        "" to NoteEdit.Append("x"),
        "uno\ndos\ntres\n".let { it to line(it, 1, "mucho más largo") },
        "uno\nbastante largo\ntres\n".let { it to line(it, 1, "x") },
        "- [ ] a\n- [ ] b\n".let { it to line(it, 0, "- [x] a") },
        "aaaa\nab\n".let { it to line(it, 0, "aa") },
        "uno\ndos".let { it to line(it, 1, "") },
    )

    private fun clean() = dir.listFiles().orEmpty().forEach { it.delete() }

    @Test
    fun `guarda y no deja nada anotado`() {
        for ((note, edit) in cases) {
            val disk = Disk().apply { text = note }
            assertEquals(SaveResult.Saved, writer(disk).save(NOTE, edit))
            assertEquals(applied(note, edit), disk.text)
            assertEquals(emptyList(), dir.listFiles().orEmpty().toList())
        }
    }

    @Test
    fun `si muere en cualquier paso, la nota queda como antes, como después o se recupera`() {
        for ((note, edit) in cases) {
            val after = applied(note, edit)
            var cut = 0
            var completed = 0
            while (true) {
                clean()
                val disk = Disk { if (it == cut) throw Killed() }.apply { text = note }
                val died = runCatching { writer(disk).save(NOTE, edit) }.exceptionOrNull() is Killed
                if (!died) break
                val left = disk.text
                disk.before = {}
                val writer = writer(disk)
                val pending = writer.unresolved()
                if (pending.isEmpty()) {
                    assertTrue(left == note || left == after, "corte $cut: <$left> y sin anotar")
                } else {
                    when (val result = writer.recover(pending.single())) {
                        Recovery.Saved -> assertEquals(after, disk.text)
                        Recovery.NotApplied -> {
                            assertEquals(note, disk.text)
                            // Lo escrito sigue en la app.
                            assertEquals(if (edit is NoteEdit.Append) edit.text else (edit as NoteEdit.ReplaceLine).new, pending.single().text)
                        }
                        else -> error("corte $cut: $result con <$left>")
                    }
                    if (left != note && left != after) completed++
                }
                cut++
            }
            assertTrue(cut > 8, "solo $cut cortes")
            // De verdad hubo notas a medias, salvo si el cambio es de un byte o solo recorta.
            if (after.length > note.length + 1) assertTrue(completed > 0, "ninguna a medias en <$note>")
        }
    }

    @Test
    fun `si vuelve a morir mientras se recupera, se recupera igual`() {
        val (note, edit) = cases[3]
        val after = applied(note, edit)
        for (first in 0..60) for (second in 0..60) {
            clean()
            val disk = Disk { if (it == first) throw Killed() }.apply { text = note }
            runCatching { writer(disk).save(NOTE, edit) }
            disk.steps = 0
            disk.before = { if (it == second) throw Killed() }
            runCatching { writer(disk).run { unresolved().forEach { recover(it) } } }
            disk.before = {}
            val results = writer(disk).run { unresolved().map { recover(it) } }
            assertTrue(results.all { it == Recovery.Saved || it == Recovery.NotApplied }, "$first, $second: $results")
            assertTrue(disk.text == note || disk.text == after, "$first, $second: <${disk.text}>")
        }
    }

    @Test
    fun `si otro la reemplaza en cualquier paso, lo suyo no se pierde y se nota`() {
        val remote = "remota\n"
        for ((note, edit) in cases) {
            val steps = Disk().apply { text = note }.also { writer(it).save(NOTE, edit) }
            assertTrue(steps.closedAt in 1 until steps.steps)
            for (at in 0 until steps.steps) {
                clean()
                val disk = Disk()
                disk.text = note
                disk.before = { if (it == at) disk.text = remote }
                val result = writer(disk).save(NOTE, edit)
                val now = disk.text
                val onTop = edit is NoteEdit.Append && now == applied(remote, edit)
                assertTrue(now == remote || onTop, "paso $at: <$now>")
                // Reemplazada antes de comprobarla y sin nuestra edición: no puede decir que guardó.
                if (at <= steps.closedAt && !onTop) assertTrue(result != SaveResult.Saved, "paso $at de <$note>")
                if (result is SaveResult.Unfinished) {
                    assertEquals(Recovery.Changed, writer(disk).recover(result.edit))
                    assertEquals(remote, disk.text)
                }
            }
        }
    }

    @Test
    fun `una nota borrada en cualquier paso no reaparece`() {
        for ((note, edit) in cases) {
            val steps = Disk().apply { text = note }.also { writer(it).save(NOTE, edit) }.steps
            for (at in 0 until steps) {
                clean()
                val disk = Disk()
                disk.text = note
                disk.before = { if (it == at) disk.text = null }
                writer(disk).save(NOTE, edit)
                assertNull(disk.text, "paso $at")
                for (pending in writer(disk).unresolved()) assertEquals(Recovery.Gone, writer(disk).recover(pending))
                assertNull(disk.text, "paso $at, al recuperar")
            }
        }
    }

    @Test
    fun `agregar usa la nota recién cambiada, y un renglón no`() {
        val old = "uno\ndos\n"
        val disk = Disk().apply { text = "nueva\n" }
        assertEquals(SaveResult.Changed, writer(disk).save(NOTE, line(old, 0, "x")))
        assertEquals("nueva\n", disk.text)
        assertEquals(SaveResult.Saved, writer(disk).save(NOTE, NoteEdit.Append("x")))
        assertEquals("nueva\nx\n", disk.text)
    }

    @Test
    fun `si no deja de cambiar, se rinde sin tocarla`() {
        val disk = Disk()
        disk.text = "0\n"
        disk.before = { disk.text = "$it\n" }
        assertEquals(SaveResult.Changed, writer(disk).save(NOTE, NoteEdit.Append("x")))
        assertTrue('x' !in disk.text!!)
        assertEquals(emptyList(), writer(disk).unresolved())
    }

    @Test
    fun `si falla a la mitad queda anotada, y se puede recuperar u olvidar`() {
        val disk = Disk().apply { text = "uno\n" }
        disk.before = { if (disk.text == "uno\nd") throw IOException("sin espacio") }
        val result = assertIs<SaveResult.Unfinished>(writer(disk).save(NOTE, NoteEdit.Append("dos")))
        assertEquals("sin espacio", result.cause?.message)
        assertEquals("dos", writer(disk).unresolved().single().text)
        // Todavía falla: sigue anotada, y otra edición de esa nota espera.
        assertFailsWith<IOException> { writer(disk).recover(result.edit) }
        disk.before = {}
        assertEquals(Recovery.Saved, writer(disk).recover(result.edit))
        assertEquals("uno\ndos\n", disk.text)
        assertEquals(emptyList(), writer(disk).unresolved())
    }

    @Test
    fun `una edición sin resolver no se pisa con otra`() {
        val disk = Disk().apply { text = "a\n" }
        FileEditJournal(dir).put(PendingEdit(NOTE, "perdido", "x\n".toByteArray(), "x\nperdido\n".toByteArray()))
        val result = assertIs<SaveResult.Unresolved>(writer(disk).save(NOTE, NoteEdit.Append("b")))
        assertEquals("perdido", result.edit.text)
        assertEquals("a\n", disk.text)
        writer(disk).discard(result.edit)
        assertEquals(SaveResult.Saved, writer(disk).save(NOTE, NoteEdit.Append("b")))
    }

    @Test
    fun `lo que no se puede editar no se toca ni se anota`() {
        val disk = Disk()
        assertEquals(SaveResult.Gone, writer(disk).save(NOTE, NoteEdit.Append("x")))
        val latin1 = byteArrayOf(0xF3.toByte())
        disk.names[NOTE] = Disk.Inode(latin1)
        assertEquals(SaveResult.NotEditable(EditResult.Reason.NotText), writer(disk).save(NOTE, NoteEdit.Append("x")))
        assertEquals(SaveResult.Same, writer(Disk().apply { text = "a" }).save(NOTE, NoteEdit.Append("")))
        assertTrue(latin1.contentEquals(disk.names[NOTE]!!.bytes))
        assertEquals(emptyList(), dir.listFiles().orEmpty().toList())
    }

    @Test
    fun `solo una mezcla exacta cuenta como nuestra`() {
        fun partial(now: String, before: String, after: String) =
            NoteWriter.isPartial(now.toByteArray(), before.toByteArray(), after.toByteArray())
        assertTrue(partial("abXd", "abcd", "abXYZ"))
        assertTrue(partial("abcdE", "abcd", "abcdEF"))
        assertTrue(partial("aXcd", "abcd", "aX"))
        for (other in listOf("abcd", "abXYZ", "abZd", "abc", "abcdZ", "")) assertTrue(!partial(other, "abcd", "abXYZ"), other)
    }

    @Test
    fun `la anotación vuelve igual, y una rota no estorba`() {
        val journal = FileEditJournal(File(dir, "ediciones"))
        assertEquals(emptyList(), journal.all())
        val before = byteArrayOf(0, -1, 13, 10)
        journal.put(PendingEdit("content://ñ", "ñ😀\n", before, ByteArray(0)))
        val read = journal.all().single()
        assertEquals("content://ñ" to "ñ😀\n", read.note to read.text)
        assertTrue(before.contentEquals(read.before) && read.after.isEmpty())
        val file = File(dir, "ediciones").listFiles()!!.single()
        file.writeBytes(file.readBytes().copyOf(12))
        assertEquals(emptyList(), journal.all())
        assertNull(journal.get("content://ñ"))
        journal.remove("content://ñ")
        journal.remove("content://ñ")
    }

    private companion object {
        const val NOTE = "nota"
    }
}
