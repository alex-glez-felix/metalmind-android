package io.github.alexglezfelix.metalmind.core

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Marcar una casilla desde la lectura: un byte, y la que se tocó. */
class TaskMarkTest {
    @TempDir
    lateinit var dir: File

    private fun boxes(text: String): List<TaskBox> = NoteMarkdown.parse(TagName.nfc(text)).blocks.flatMap { block ->
        when (block) {
            is Block.Paragraphs -> block.rich.spans.filterIsInstance<TaskBox>()
            else -> emptyList()
        }
    }

    private fun toggle(note: String, n: Int): EditResult {
        val box = boxes(note)[n]
        return NoteEditor.apply(note.toByteArray(), NoteEdit.Check(TagName.nfc(note), TaskMark(box.line, box.column, box.checked)))
    }

    private fun toggled(note: String, n: Int) = String(assertIs<EditResult.Edited>(toggle(note, n)).note)

    @Test
    fun `cambia solo la que se tocó`() {
        val note = "\uFEFF---\ntags: [a]\n---\nCafe\u0301\r\n- [ ] uno\r\n- [ ] uno\n  - [x] dentro\n> - [ ] en cita\n1. [ ] número\n* [-] a medias\n```\n- [ ] código\n```\n- [ ] fin"
        val boxes = boxes(note)
        assertEquals(listOf(false, false, true, false, false, true, false), boxes.map { it.checked })
        assertEquals(note.replaceFirst("- [ ] uno\n", "- [x] uno\n"), toggled(note, 1))
        assertEquals(note.replace("[x] dentro", "[ ] dentro"), toggled(note, 2))
        assertEquals(note.replace("> - [ ]", "> - [x]"), toggled(note, 3))
        assertEquals(note.replace("1. [ ]", "1. [x]"), toggled(note, 4))
        assertEquals(note.replace("[-]", "[ ]"), toggled(note, 5))
        assertEquals(note.replace("- [ ] fin", "- [x] fin"), toggled(note, 6))
        for (n in boxes.indices) assertEquals(note.toByteArray().size, toggled(note, n).toByteArray().size)
    }

    @Test
    fun `en el primer renglón, también con BOM`() {
        assertEquals("- [x] a", toggled("- [ ] a", 0))
        assertEquals("\uFEFF- [x] a", toggled("\uFEFF- [ ] a", 0))
    }

    @Test
    fun `si la nota ya es otra, no marca`() {
        val seen = "- [ ] a\n- [ ] a\n"
        val mark = TaskMark(1, 3, false)
        for (now in listOf("- [ ] a\n- [ ] a\n- [ ] a\n", "x\n- [ ] a\n- [ ] a\n", "")) {
            assertEquals(EditResult.Changed, NoteEditor.apply(now.toByteArray(), NoteEdit.Check(seen, mark)))
        }
        assertEquals("- [ ] a\n- [x] a\n", mark.toggle(seen))
        // Donde no hay una casilla así.
        for (wrong in listOf(TaskMark(1, 3, true), TaskMark(1, 4, false), TaskMark(5, 3, false), TaskMark(0, 0, false), TaskMark(0, 90, false))) assertNull(wrong.toggle(seen), "$wrong")
    }

    @Test
    fun `varias seguidas, partiendo de cómo quedó la anterior`() {
        val disk = Disk().apply { text = "- [ ] a\n- [ ] b\n- [x] c\n" }
        val writer = NoteWriter(disk, FileEditJournal(File(dir, "ediciones")))
        val editing = NoteEditing(writer, FileNoteDrafts(File(dir, "borradores")), NoteAppender(writer, object : AppendDrafts {
            override fun load(note: String) = ""
            override fun save(note: String, text: String) = Unit
        }))
        var seen = disk.text!!
        for (box in boxes(seen)) {
            val mark = TaskMark(box.line, box.column, box.checked)
            assertEquals(SaveResult.Saved, editing.change(NOTE, NoteEdit.Check(seen, mark)))
            seen = mark.toggle(seen)!!
        }
        assertEquals("- [x] a\n- [x] b\n- [ ] c\n", disk.text)
        assertEquals(seen, disk.text)
    }

    @Test
    fun `al azar, cada casilla que se ve cambia una marca y ninguna otra cosa`() {
        val random = Random(4)
        val pieces = listOf("- [ ] a", "- [x] b", "  - [ ] c", "\t* [X] d", "> - [ ] e", "> > + [-] f", "texto e\u0301", "", "```", "- [ ]", "%%", "%% x %% y", "$$", "| a |", "|--|", "- [ ] [[a]] #b", "1) [ ] g", "> [!todo] - [ ] h", "- ```", "- [ ] ![[f.png]]")
        var seen = 0
        repeat(10_000) {
            val eol = if (random.nextInt(4) == 0) "\r\n" else "\n"
            val note = (if (random.nextInt(5) == 0) "\uFEFF" else "") + List(random.nextInt(1, 15)) { pieces.random(random) }.joinToString(eol)
            for ((n, box) in boxes(note).withIndex()) {
                seen++
                val after = toggled(note, n)
                val before = note.toByteArray()
                val now = after.toByteArray()
                assertEquals(before.size, now.size, "<$note>")
                val different = before.indices.filter { before[it] != now[it] }
                assertEquals(1, different.size, "<$note>")
                // La misma casilla, y solo ella, cambió de estado.
                assertEquals(boxes(note).mapIndexed { i, other -> if (i == n) !other.checked else other.checked }, boxes(after).map { it.checked }, "<$note>")
                assertContentEquals(before, toggled(after, n).toByteArray().let { back -> if (note.toByteArray()[different[0]] == ' '.code.toByte() || box.checked && String(before, different[0], 1) == "x") back else before })
            }
        }
        assertTrue(seen > 5_000, "$seen")
    }
}
