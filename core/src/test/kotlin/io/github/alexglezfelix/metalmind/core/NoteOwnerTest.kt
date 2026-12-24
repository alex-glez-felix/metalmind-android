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

    /** Lo que quedó tras un cierre a medio guardar [before] como [after], con la nota diciendo ahora [now]. */
    private fun crashed(before: String, after: String, now: String): Disk {
        clean()
        journal.put(PendingEdit(NOTE, after, before.toByteArray(), after.toByteArray(), PendingEdit.Kind.Rewrite))
        NoteWriter(Disk(), FileEditJournal(File(dir, "otro"))).let { NoteEditing(it, drafts, NoteAppender(it, appends)) }
            .keep(NoteDraft(NOTE, before.toByteArray(), after, 0))
        return Disk().apply { text = now }
    }

    @Test
    fun `tras un cierre, de lo mío solo se pone lo que no se ve en la nota`() {
        val cases = listOf(
            // Llegó, y otro equipo quitó un renglón mío: los demás no se repiten.
            listOf("a\n", "a\nuno\ndos\n", "a\ndos\n", "a\nuno\ndos\n"),
            // No llegó, y otro equipo agregó el mismo renglón: lo que quité aquí sigue quitado.
            listOf("a\nsecreto\nb\n", "a\nb\n- pan\n", "a\nsecreto\nb\n- pan\n", "a\nb\n- pan\n"),
            // Llegó todo, y otro equipo siguió: no hay nada que poner.
            listOf("a\n", "a\nuno\n", "x\na\nuno\n", "x\na\nuno\n"),
            // No llegó nada.
            listOf("a\nb\n", "a\nmio\nb\n", "a\nb\nsuyo\n", "a\nmio\nb\nsuyo\n"),
            // Llegó, y después algo suyo antes de lo mío, con mi renglón vacío.
            listOf("a\nb\n", "b\n\nmio\n", "b\nsuyo\n\nmio\nmás\n", "b\nsuyo\n\nmio\nmás\n"),
        )
        for ((before, after, now, want) in cases) {
            val disk = crashed(before, after, now)
            val editing = editing(disk)
            editing.recover { true }
            assertEquals(0, journal.all().size)
            editing.draft(NOTE)?.let { assertIs<EditorResult.Saved>(editing.save(it), "<$now>") }
            assertEquals(want, disk.text)
        }
    }

    @Test
    fun `si a la nota le falta algo que nadie quitó, queda en un borrador que pregunta`() {
        // Un apagón a media escritura: ni la de antes ni la de después, ni una mezcla de las dos.
        val disk = crashed("a\nimportante\nb\n", "mio\na\nimportante\nb\n", "mio\na\nimpo\u0000\u0000\nb\n")
        val editing = editing(disk)
        editing.recover { true }
        val draft = assertNotNull(editing.draft(NOTE))
        assertTrue(draft.ask)
        val conflict = assertIs<EditorResult.Conflict>(editing.save(draft))
        // Lo que viene elegido la deja entera.
        val answers = Rewrite.Answers(NoteVersion.of(conflict.theirs), conflict.merged.conflicts.map { MergeChoice.Both })
        assertIs<EditorResult.Saved>(editing.save(editing.draft(NOTE)!!, answers))
        for (line in listOf("mio", "a", "importante", "b")) assertEquals(1, disk.text!!.split('\n').count { it == line }, "$line en <${disk.text}>")
        // También si se descarta lo escrito.
        val again = crashed("a\nimportante\nb\n", "mio\na\nimportante\nb\n", "mio\na\nimpo\u0000\u0000\nb\n")
        editing(again).discard(NOTE)
        assertTrue("importante" in assertNotNull(drafts.load(NOTE)).text)
    }

    @Test
    fun `tras un cierre, ante la duda pregunta y mientras tanto no toca la nota`() {
        val cases = listOf(
            // En la computadora se desmarcó una de las dos, o nunca se llegó a marcar: viene elegido lo de aquí.
            listOf("- [ ] a\n- [ ] b\n", "- [x] a\n- [x] b\n", "- [ ] a\n- [x] b\n", "- [x] a\n- [x] b\n"),
            // Allá se borró un renglón que ya estaba: no vuelve sin pedirlo.
            listOf("a\nviejo\nb\n", "a\nviejo\nb\nmio\n", "a\nb\nmio\n", "a\nb\nmio\n"),
        )
        for ((before, after, now, want) in cases) {
            val disk = crashed(before, after, now)
            val editing = editing(disk)
            editing.recover { true }
            assertEquals(now, disk.text)
            val conflict = assertIs<EditorResult.Conflict>(editing.save(assertNotNull(editing.draft(NOTE))), now)
            assertEquals(now, disk.text)
            val answers = Rewrite.Answers(NoteVersion.of(conflict.theirs), conflict.merged.conflicts.map { MergeChoice.Both })
            assertIs<EditorResult.Saved>(editing.save(editing.draft(NOTE)!!, answers))
            assertEquals(want, disk.text)
            assertNull(editing.draft(NOTE))
        }
    }

    @Test
    fun `medio emoji se queda en el borrador, y en la nota no estorba`() {
        val disk = Disk().apply { text = "a\n" }
        val editing = editing(disk)
        val half = "a\nuna idea \uD83D\n\uDE00 y 😀\n"
        val kept = editing.keep(open(editing).typed(half))
        assertEquals(half, kept.text)
        assertEquals(half, drafts.load(NOTE)?.text)
        assertIs<EditorResult.Saved>(editing.save(kept))
        assertEquals("a\nuna idea \uFFFD\n\uFFFD y 😀\n", disk.text)
        assertNull(editing.draft(NOTE))
    }

    @Test
    fun `un borrador de la versión anterior se lee igual`() {
        val file = File(dir, "borradores").also { drafts.save(NoteDraft(NOTE, "a\n".toByteArray(), "x", 0)) }.listFiles()!!.single()
        java.io.DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(2)
            out.writeUTF(NOTE)
            out.writeInt(3)
            out.writeBoolean(true)
            out.writeLong(7)
            for (part in listOf("a\n", "añadí 😀\n").map { it.toByteArray() }) {
                out.writeInt(part.size)
                out.write(part)
            }
        }
        val draft = assertNotNull(drafts.load(NOTE))
        assertEquals(listOf("a\n", "añadí 😀\n", 3, true, 7L), listOf(String(draft.base), draft.text, draft.cursor, draft.ask, draft.version))
        assertEquals(setOf(NOTE), drafts.notes())
    }

    @Test
    fun `descartar tras un No se guardó deja la nota como estaba, aunque sí hubiera quedado`() {
        var told = 0
        for (at in 0..80) {
            clean()
            val disk = Disk { if (it >= at) throw IOException("EIO") }.apply { text = whole }
            val editing = editing(disk)
            val result = editing.save(NoteDraft(NOTE, whole.toByteArray(), longer, 0))
            disk.before = {}
            if (result !is EditorResult.NotSaved) continue
            told++
            editing.discard(NOTE)
            assertEquals(whole, disk.text, "$at")
            assertNull(editing.draft(NOTE))
        }
        assertTrue(told > 20)
    }

    @Test
    fun `morir en cualquier paso de Separar no repite lo que sigue en la nota`() {
        for (die in 0..60) {
            clean()
            val disk = Disk().apply { text = "x\na\n" }
            val cutDrafts = object : NoteDrafts by drafts {
                override fun save(draft: NoteDraft) = disk.before(disk.steps++).also { drafts.save(draft) }
            }
            val cut = CutJournal(File(dir, "ediciones"), disk)
            val saved = assertIs<EditorResult.Saved>(editing(disk, cutDrafts, cut).save(NoteDraft(NOTE, "a\n".toByteArray(), "a\nmio\n", 0)))
            disk.steps = 0
            disk.before = { if (it == die) throw Killed() }
            runCatching { editing(disk, cutDrafts, cut).undo(assertNotNull(saved.joined)) }
            disk.before = {}
            val editing = editing(disk)
            editing.recover { true }
            val open = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE))
            if (open.unsaved) {
                val result = editing.save(open.draft)
                if (result is EditorResult.Conflict) {
                    val answers = Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both })
                    assertIs<EditorResult.Saved>(editing.save(editing.draft(NOTE)!!, answers), "$die")
                }
            }
            assertEquals("x\na\nmio\n", disk.text, "$die")
        }
    }

    @Test
    fun `Separar sin espacio no cambia nada, ni de qué parte lo escrito después`() {
        var left = Int.MAX_VALUE
        fun spend() { if (left-- <= 0) throw IOException("No space left on device") }
        for (room in 0..3) {
            clean()
            left = Int.MAX_VALUE
            val disk = Disk().apply { text = "x\na\n" }
            val tightDrafts = object : NoteDrafts by drafts {
                override fun save(draft: NoteDraft) = spend().also { drafts.save(draft) }
            }
            val tightJournal = object : EditJournal by journal {
                override fun put(edit: PendingEdit) = spend().also { journal.put(edit) }
            }
            val editing = editing(disk, tightDrafts, tightJournal)
            val saved = assertIs<EditorResult.Saved>(editing.save(NoteDraft(NOTE, "a\n".toByteArray(), "a\nmio\n", 0)))
            assertEquals("x\na\nmio\n", disk.text)
            val kept = editing.keep(NoteDraft(NOTE, saved.note, "x\na\nmio\nsigo\n", 0, version = 5))
            left = room
            val undone = editing.undo(assertNotNull(saved.joined), kept.text, kept.base, kept.version)
            left = Int.MAX_VALUE
            if (undone) continue
            assertEquals("x\na\nmio\n", disk.text, "$room")
            val draft = assertNotNull(editing.draft(NOTE))
            assertEquals(kept.text, draft.text, "$room")
            assertIs<EditorResult.Saved>(editing.save(draft), "$room")
            assertEquals("x\na\nmio\nsigo\n", disk.text, "$room")
        }
    }

    @Test
    fun `quien manda dos veces sin leer lo que quedó no repite lo suyo`() {
        val editing = editing(Disk().apply { text = "a\n" })
        val one = open(editing)
        val two = open(editing)
        editing.keep(one.typed("a\nde la otra\n"))
        editing.keep(two.typed("a\nmio\n"))
        assertEquals("a\nde la otra\nmio\nsigo\n", editing.keep(two.typed("a\nmio\nsigo\n")).text)
    }

    @Test
    fun `un choque dice si lo escrito quedó en borrador`() {
        var full = false
        val tight = object : NoteDrafts by drafts {
            override fun save(draft: NoteDraft) = if (full) throw IOException("No space left on device") else drafts.save(draft)
        }
        val disk = Disk().apply { text = "a\n" }
        val editing = editing(disk, tight)
        val kept = editing.keep(open(editing).typed("uno\n"))
        disk.text = "b\n"
        assertTrue(assertIs<EditorResult.Conflict>(editing.save(kept)).kept)
        full = true
        assertEquals(false, assertIs<EditorResult.Conflict>(editing.save(editing.draft(NOTE)!!.typed("uno y dos\n"))).kept)
        // Un borrador que no se puede volver a leer no cuenta.
        val blind = object : NoteDrafts by drafts {
            override fun load(note: String): NoteDraft? = null
        }
        assertFailsWith<IOException> { editing(disk, blind).keep(kept) }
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
