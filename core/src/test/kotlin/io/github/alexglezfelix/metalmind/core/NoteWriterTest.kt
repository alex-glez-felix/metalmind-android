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

    private fun writer(disk: Disk) = NoteWriter(disk, CutJournal(dir, disk))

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
        // La nota no es la de antes ni la de después: no se olvida sin más.
        assertEquals(false, writer(disk).discard(result.edit))
        assertEquals(1, writer(disk).unresolved().size)
        writer(disk).forget(result.edit)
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
        // Creciendo, lo del final va primero: todo lo de antes, y detrás lo nuevo.
        assertTrue(partial("abcdZ", "abcd", "abXYZ"))
        assertTrue(partial("abXdZ", "abcd", "abXYZ"))
        for (other in listOf("abcd", "abXYZ", "abZd", "abc", "abcdQ", "abcdZZ", "")) assertTrue(!partial(other, "abcd", "abXYZ"), other)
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

    @Test
    fun `sin espacio, la nota queda entera, se corte donde se corte`() {
        val note = "a\nb\nimportante\n"
        for (edit in listOf(line(note, 0, "un renglón nuevo y mucho más largo que antes"), NoteEdit.Append("agregado"), line(note, 1, "bb"))) {
            val after = applied(note, edit)
            for (capacity in note.toByteArray().size until after.toByteArray().size) {
                clean()
                val disk = Disk().apply {
                    text = note
                    this.capacity = capacity
                }
                val writer = writer(disk)
                val result = assertIs<SaveResult.Unfinished>(writer.save(NOTE, edit), "$capacity")
                assertEquals(note, disk.text, "con $capacity")
                assertEquals(Recovery.NotApplied, writer.recover(result.edit))
                // Y con espacio otra vez, se puede.
                writer.discard(result.edit)
                disk.capacity = Int.MAX_VALUE
                assertEquals(SaveResult.Saved, writer.save(NOTE, edit))
                assertEquals(after, disk.text)
            }
        }
    }

    @Test
    fun `fallar, volver a fallar y morir en cualquier paso deja siempre algo que se reconoce`() {
        for ((note, edit) in cases) {
            val after = applied(note, edit)
            val random = kotlin.random.Random(9)
            repeat(3_000) { round ->
                clean()
                val disk = Disk().apply { text = note }
                repeat(random.nextInt(1, 5)) { life ->
                    disk.steps = 0
                    val fail = random.nextInt(0, 40).let { it..it + listOf(0, 1, 5, 30).random(random) }
                    val die = random.nextInt(0, 90)
                    disk.before = { if (it == die) throw Killed() else if (it in fail) throw IOException("EIO") }
                    try {
                        val writer = writer(disk)
                        if (life == 0) writer.save(NOTE, edit)
                        writer.unresolved().forEach { if (random.nextBoolean()) writer.recover(it) else writer.discard(it) }
                    } catch (_: Killed) {
                    } catch (_: IOException) {
                    }
                }
                disk.before = {}
                val writer = writer(disk)
                val results = writer.unresolved().map { writer.recover(it) }
                assertTrue(results.all { it == Recovery.Saved || it == Recovery.NotApplied }, "ronda $round: $results <${disk.text}>")
                assertTrue(disk.text == note || disk.text == after, "ronda $round: <${disk.text}>")
            }
        }
    }

    @Test
    fun `tras un cierre, lo que otro equipo deshizo a medias no se toma por escritura a medias`() {
        fun left(before: String, after: String, now: String): Pair<Recovery, String?> {
            clean()
            FileEditJournal(dir).put(PendingEdit(NOTE, "", before.toByteArray(), after.toByteArray()))
            val disk = Disk().apply { text = now }
            return writer(disk).run { recover(unresolved().single()) } to disk.text
        }
        for (now in listOf("- [ ] a\n- [x] b\n", "- [x] a\n- [ ] b\n")) {
            assertEquals(Recovery.Changed to now, left("- [ ] a\n- [ ] b\n", "- [x] a\n- [x] b\n", now))
        }
        // Un renglón partido, uno repetido o uno que falta no los deja nadie más.
        assertEquals(Recovery.Saved to "UNO\nDOS\n", left("uno\ndos\n", "UNO\nDOS\n", "UNo\ndos\n"))
        assertEquals(Recovery.Saved to "a\r\nb\r\n\r\nc", left("a\r\n", "a\r\nb\r\n\r\nc", "a\r\nb\r\n\r"))
        assertTrue(!NoteWriter.isWhole("a\na\n".toByteArray(), "a\nb\n".toByteArray(), "b\na\n".toByteArray()))
    }

    @Test
    fun `si solo falla quitar la anotación, la nota está guardada`() {
        var stuck = true
        val journal = object : EditJournal by FileEditJournal(dir) {
            override fun remove(note: String) = if (stuck) throw IOException("EIO") else FileEditJournal(dir).remove(note)
        }
        val disk = Disk().apply { text = "a\n" }
        val writer = NoteWriter(disk, journal)
        assertEquals(SaveResult.Saved, writer.save(NOTE, NoteEdit.Append("b")))
        assertEquals("a\nb\n", disk.text)
        // Ya se dijo: no hay nada que resolver, ni que devolver.
        assertEquals(emptyList(), writer.unresolved())
        assertEquals(SaveResult.Saved, writer.save(NOTE, NoteEdit.Append("c")))
        stuck = false
        assertEquals(emptyList(), writer.unresolved())
        assertEquals("a\nb\nc\n", disk.text)
        assertEquals(emptyList(), dir.listFiles().orEmpty().toList())
    }

    @Test
    fun `olvidar una edición a medias devuelve la nota, y si no se puede no la olvida`() {
        for ((note, edit) in cases) {
            var cut = 0
            while (true) {
                clean()
                val disk = Disk { if (it == cut) throw Killed() }.apply { text = note }
                if (runCatching { writer(disk).save(NOTE, edit) }.exceptionOrNull() !is Killed) break
                disk.before = {}
                val left = disk.text
                val writer = writer(disk)
                val pending = writer.unresolved().singleOrNull()
                // También si quedó entera y no se llegó a saber.
                if (pending != null && left != note) {
                    // El almacenamiento no responde.
                    disk.before = { throw IOException("no responde") }
                    assertFailsWith<IOException> { writer.discard(pending) }
                    assertEquals(1, writer.unresolved().size, "corte $cut")
                    disk.before = {}
                    writer.discard(pending)
                    assertEquals(note, disk.text, "corte $cut")
                    assertEquals(0, writer.unresolved().size)
                }
                cut++
            }
        }
    }
}
