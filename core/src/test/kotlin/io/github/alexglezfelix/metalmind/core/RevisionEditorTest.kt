package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Revisión independiente del editor: cada prueba dice lo que debería pasar. Las que fallan son hallazgos. */
class RevisionEditorTest {
    @TempDir
    lateinit var dir: File

    private class Memory : AppendDrafts {
        val texts = HashMap<String, String>()
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) {
            if (text.isEmpty()) texts.remove(note) else texts[note] = text
        }
    }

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
    private val journal get() = FileEditJournal(File(dir, "ediciones"))
    private fun writer(disk: Disk) = NoteWriter(disk, CutJournal(File(dir, "ediciones"), disk))
    private fun editing(disk: Disk) = writer(disk).let { NoteEditing(it, CutDrafts(drafts, disk), NoteAppender(it, appends)) }
    private fun clean() = dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    private fun draft(base: String, text: String, ask: Boolean = false) = NoteDraft(NOTE, base.toByteArray(), text, 0, ask)
    private fun lines(text: String) = assertNotNull(NoteLines.of(text.toByteArray()))
    private fun merge(base: String, mine: String, theirs: String, ask: Boolean = false) = NoteMerge.merge(lines(base), mine, lines(theirs), ask)

    /** El almacenamiento se llena al crecer la nota: lo ya reservado se escribe, lo demás no. */
    private fun fullDisk(note: String, after: String): Disk {
        val disk = Disk().apply { text = note }
        disk.before = { if (disk.text == after.take(note.length)) throw IOException("ENOSPC") }
        return disk
    }

    private val before = "a\nb\nimportante\n"
    private val longer = "un renglon nuevo y largo\n$before"

    @Test
    fun `H1 descartar tras un guardado cortado no deja la nota mutilada`() {
        val disk = fullDisk(before, longer)
        val editing = editing(disk)
        // Un renglón nuevo arriba: lo de abajo se corre.
        assertIs<EditorResult.NotSaved>(editing.save(draft(before, longer)))
        val left = disk.text
        // «Descartar cambios: la nota queda como está en el vault», ya con espacio.
        disk.before = {}
        editing.discard(NOTE)
        editing(disk).recover { true }
        assertEquals(before, disk.text, "quedó a medias en el corte: <$left>")
    }

    @Test
    fun `H1b un guardado que falla por espacio no deja la nota cortada`() {
        val disk = fullDisk(before, longer)
        assertIs<EditorResult.NotSaved>(editing(disk).save(draft(before, longer)))
        assertTrue("importante" in disk.text!!, "dice «no se guardó» y la nota quedó <${disk.text}>")
    }

    @Test
    fun `H2 morir tras escribir, y que otro equipo agregue algo, no repite lo mío`() {
        val base = "a\n"
        val typed = "a\nmio\n"
        val repeated = ArrayList<String>()
        var at = 0
        while (true) {
            clean()
            val disk = Disk { if (it == at) throw Killed() }.apply { text = base }
            drafts.save(draft(base, typed))
            val died = runCatching { editing(disk).save(draft(base, typed)) }.exceptionOrNull() is Killed
            if (!died) break
            disk.before = {}
            // Con la app cerrada, la nota llega a la computadora, que le agrega algo y la devuelve.
            if (disk.text == typed) disk.text = typed + "fuera\n"
            val later = editing(disk)
            later.recover { true }
            val open = assertIs<NoteEditing.Opened.Draft>(later.open(NOTE))
            if (open.unsaved) later.save(open.draft)
            val times = disk.text!!.split('\n').count { it == "mio" }
            if (times != 1) repeated += "corte $at: <${disk.text}>"
            at++
        }
        assertEquals(emptyList(), repeated)
    }

    @Test
    fun `H3 con el borrador ilegible, lo escrito sale de la anotación`() {
        // La anotación se baja a disco (fsync); el borrador, no: tras un apagón puede quedar vacío.
        val disk = Disk().apply { text = "a\n" }
        journal.put(PendingEdit(NOTE, "a\nlo escrito\n", "a\n".toByteArray(), "a\nlo escrito\n".toByteArray(), PendingEdit.Kind.Rewrite))
        drafts.save(draft("a\n", "a\nlo escrito\n"))
        File(dir, "borradores").listFiles()!!.single().writeBytes(ByteArray(0))
        val editing = editing(disk)
        editing.recover { true }
        val open = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE)).draft
        assertTrue("lo escrito" in open.text || "lo escrito" in disk.text!!, "no está ni en la nota ni en el editor, y la anotación ya se borró: ${journal.all().size}")
    }

    @Test
    fun `H4 los dos agregan al final y aquí sin salto, se juntan`() {
        // Lo normal al escribir en el teléfono: no se teclea Enter después del último renglón.
        assertEquals(emptyList(), merge("a\n", "a\nmio", "a\nfuera\n").conflicts)
    }

    @Test
    fun `H5 tras separar, guardar lo que viene elegido no repite ni revive renglones`() {
        val base = "uno\ndos\ntres\ncuatro\n"
        val merged = merge(base, "UNO\ndos\ntres\ncuatro\n", "uno\ndos\ntres\n", ask = true)
        val result = String(merged.bytes(merged.conflicts.map { MergeChoice.Both }))
        assertEquals("UNO\ndos\ntres\n", result)
    }

    @Test
    fun `H6 pegar texto con saltos de Windows no mete retornos de carro`() {
        val results = listOf("a\nb\n", "a\r\nb\r\n").map { note ->
            String(NoteMerge.merge(lines(note), "a\nx\r\ny\r\nb\n", lines(note)).bytes()).replace("\r", "CR ").replace("\n", "LF ")
        }
        assertEquals(listOf("aLF xLF yLF bLF ", "aCR LF xCR LF yCR LF bCR LF "), results)
    }

    @Test
    fun `H7 si Separar no se puede, el borrador más nuevo sigue`() {
        val disk = Disk().apply { text = "a\nb\nC\n" }
        val editing = editing(disk)
        val joined = assertNotNull(assertIs<EditorResult.Saved>(editing.save(draft("a\nb\nc\n", "A\nb\nc\n"))).joined)
        // Se siguió escribiendo (borrador), y la nota volvió a cambiar por fuera.
        editing.keep(draft("A\nb\nC\n", "A\nb\nC\nescrito después\n"))
        disk.text = "otra cosa\n"
        assertTrue(!editing.undo(joined))
        assertEquals("A\nb\nC\nescrito después\n", drafts.load(NOTE)?.text)
    }

    @Test
    fun `H8 Las dos en el frontmatter no deja claves repetidas`() {
        val base = "---\ntitle: x\nfecha: hoy\n---\ncuerpo\n"
        val merged = merge(base, base.replace("fecha", "tags: [a]\nfecha"), base.replace("title: x", "title: y"))
        val yaml = Frontmatter.split(String(merged.bytes(merged.conflicts.map { MergeChoice.Both })))!!.yaml
        val keys = yaml.lines().filter { ':' in it }.map { it.substringBefore(':') }
        assertEquals(keys.distinct(), keys, yaml)
    }

    @Test
    fun `H9 agregar con un guardado del editor a medias no lo repite después`() {
        val disk = Disk().apply { text = "a\n" }
        drafts.save(draft("a\n", "a\nmio\n"))
        // El editor escribió la nota y no alcanzó a comprobarla.
        journal.put(PendingEdit(NOTE, "a\nmio\n", "a\n".toByteArray(), "a\nmio\n".toByteArray(), PendingEdit.Kind.Rewrite))
        disk.text = "a\nmio\n"
        val writer = writer(disk)
        val appender = NoteAppender(writer, appends)
        assertEquals(AppendResult.Saved, appender.append(NOTE, "agregado"))
        val editing = NoteEditing(writer, drafts, appender)
        val open = assertIs<NoteEditing.Opened.Draft>(editing.open(NOTE))
        if (open.unsaved) editing.save(open.draft)
        assertEquals("a\nmio\nagregado\n", disk.text)
    }

    @Test
    fun `al azar, morir en cualquier paso con la nota cambiando por fuera no pierde nada`() {
        val random = Random(99)
        val lost = ArrayList<String>()
        repeat(4_000) {
            clean()
            appends.texts.clear()
            val eol = listOf("\n", "\r\n").random(random)
            val size = random.nextInt(0, 6)
            val base = (0 until size).joinToString("") { "b$it$eol" }.let { if (random.nextBoolean()) it.removeSuffix(eol) else it }
            var n = 0
            fun edit(text: String, who: String) = text.split('\n').flatMap { l ->
                when (random.nextInt(8)) { 0 -> listOf("$who${n++}", l); 1 -> listOf(l, "$who${n++}"); 2 -> listOf("$who${n++}"); else -> listOf(l) }
            }.joinToString("\n")
            val typed = edit(lines(base).text, "mio")
            val at = random.nextInt(0, 60)
            val disk = Disk { if (it == at) throw Killed() }.apply { text = base }
            drafts.save(draft(base, typed))
            runCatching { editing(disk).save(draft(base, typed)) }
            disk.before = {}
            // Lo de fuera parte de una nota entera, no de una a medias.
            if (disk.text == base) disk.text = edit(base, "fuera")
            // A medias no es algo que haya llegado: la app tiene que completarla.
            val arrived = disk.text!!.takeIf { "fuera" in it }.orEmpty()
            val later = editing(disk)
            later.recover { true }
            val open = assertIs<NoteEditing.Opened.Draft>(later.open(NOTE))
            if (open.unsaved) {
                val result = later.save(open.draft)
                if (result is EditorResult.Conflict) {
                    later.save(open.draft, Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
                }
            }
            val end = disk.text!!.split('\n').map { it.trimEnd('\r') }
            for (line in typed.split('\n') + arrived.split('\n').map { it.trimEnd('\r') }) {
                if ((line.startsWith("mio") || line.startsWith("fuera")) && end.count { it == line } != 1) lost += "$line x${end.count { it == line }} corte $at base <$base> mío <$typed> llegó <$arrived> quedó <${disk.text}>"
            }
        }
        assertEquals(emptyList(), lost.take(3), "${lost.size} casos")
    }
}
