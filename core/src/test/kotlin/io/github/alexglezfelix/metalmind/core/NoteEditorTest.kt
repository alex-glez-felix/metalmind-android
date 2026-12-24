package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class NoteEditorTest {
    private fun edited(note: ByteArray, edit: NoteEdit): ByteArray =
        assertIs<EditResult.Edited>(NoteEditor.apply(note, edit)).note

    private fun append(note: String, text: String) = String(edited(note.toByteArray(), NoteEdit.Append(text)))

    private fun replace(note: String, line: Int, new: String): String {
        val bytes = note.toByteArray()
        return String(edited(bytes, NoteEdit.ReplaceLine(NoteVersion.of(bytes), line, new)))
    }

    // --- Agregar ---

    @Test
    fun `agrega al final en su propio renglón`() {
        assertEquals("uno\ndos\n", append("uno\n", "dos"))
        assertEquals("uno\n\ndos\n", append("uno\n\n", "dos"))
    }

    @Test
    fun `sin salto final, lo pone antes`() {
        assertEquals("uno\ndos\n", append("uno", "dos"))
    }

    @Test
    fun `lo agregado va tal cual, con los saltos del final en uno`() {
        assertEquals("a\n  - x  \n\n#tag\n", append("a\n", "  - x  \n\n#tag\n\n\n"))
    }

    @Test
    fun `en un archivo vacío queda solo lo agregado`() {
        assertEquals("hola\n", append("", "hola"))
        // Un BOM solo también es una nota vacía.
        assertEquals("\uFEFFhola\n", append("\uFEFF", "hola"))
    }

    @Test
    fun `usa los saltos de línea de la nota`() {
        assertEquals("a\r\nb\r\nc\r\nd\r\n", append("a\r\nb\r\n", "c\nd"))
        assertEquals("a\r\nb\r\nc\r\n", append("a\r\nb", "c"))
        assertEquals("a\nb\nc\n", append("a\n", "b\r\nc"))
    }

    @Test
    fun `agregar vale aunque la nota sea otra, y sin nada escrito no cambia nada`() {
        assertEquals("otra\nx\n", append("otra\n", "x"))
        assertEquals(EditResult.Same, NoteEditor.apply("a".toByteArray(), NoteEdit.Append(" \n")))
    }

    // --- Un renglón ---

    @Test
    fun `cambia solo ese renglón`() {
        assertEquals("uno\nDOS\ntres\n", replace("uno\ndos\ntres\n", 1, "DOS"))
        assertEquals("uno\n\ntres", replace("uno\ndos\ntres", 1, ""))
        assertEquals("uno\ndos\nTRES", replace("uno\ndos\ntres", 2, "TRES"))
    }

    @Test
    fun `conserva el BOM y los CRLF`() {
        assertEquals("\uFEFFA\r\nb\r\n", replace("\uFEFFa\r\nb\r\n", 0, "A"))
        assertEquals("a\r\nB\r\nc\n", replace("a\r\nb\r\nc\n", 1, "B"))
    }

    @Test
    fun `los acentos en NFD de los demás renglones no pasan a NFC`() {
        val nfd = "cancio\u0301n"
        assertEquals("$nfd\nx\n$nfd\n", replace("$nfd\nmal\n$nfd\n", 1, "x"))
        assertEquals("$nfd\ncanción\n", append("$nfd\n", "canción"))
    }

    @Test
    fun `con renglones iguales cambia el que se eligió`() {
        assertEquals("- [ ] a\n- [x] a\n- [ ] a\n", replace("- [ ] a\n- [ ] a\n- [ ] a\n", 1, "- [x] a"))
    }

    @Test
    fun `si la nota cambió, no toca nada aunque ese renglón diga lo mismo`() {
        val seen = NoteVersion.of("# Uno\n- [ ] a\n# Dos\n- [ ] a\n".toByteArray())
        // Con dos renglones más arriba, el 3 sigue diciendo lo mismo, pero ahora es el de «Uno».
        val now = "nuevo\nnuevo\n# Uno\n- [ ] a\n# Dos\n- [ ] a\n".toByteArray()
        assertEquals("- [ ] a", NoteEditor.lines(now)!![3])
        assertEquals(EditResult.Changed, NoteEditor.apply(now, NoteEdit.ReplaceLine(seen, 3, "- [x] a")))
    }

    @Test
    fun `el mismo texto no es un cambio`() {
        val note = "a\nb\n".toByteArray()
        assertEquals(EditResult.Same, NoteEditor.apply(note, NoteEdit.ReplaceLine(NoteVersion.of(note), 1, "b")))
    }

    @Test
    fun `un renglón no lleva saltos y tiene que existir`() {
        val note = "a\n".toByteArray()
        val seen = NoteVersion.of(note)
        assertFailsWith<IllegalArgumentException> { NoteEdit.ReplaceLine(seen, 0, "x\ny") }
        assertFailsWith<IllegalArgumentException> { NoteEditor.apply(note, NoteEdit.ReplaceLine(seen, 1, "x")) }
        val empty = ByteArray(0)
        assertFailsWith<IllegalArgumentException> {
            NoteEditor.apply(empty, NoteEdit.ReplaceLine(NoteVersion.of(empty), 0, "x"))
        }
    }

    // --- Lo que no se edita ---

    @Test
    fun `lo que no es UTF-8 no se edita`() {
        val latin1 = "canci".toByteArray() + 0xF3.toByte() + "n\n".toByteArray()
        val cut = "año".toByteArray().copyOf(2)
        for (note in listOf(latin1, cut)) {
            for (edit in listOf(NoteEdit.Append("x"), NoteEdit.ReplaceLine(NoteVersion.of(note), 0, "x"))) {
                assertEquals(EditResult.NotEditable(EditResult.Reason.NotText), NoteEditor.apply(note, edit))
            }
            assertNull(NoteEditor.lines(note))
        }
    }

    @Test
    fun `una nota enorme no se edita, ni crece hasta serlo`() {
        val tooBig = EditResult.NotEditable(EditResult.Reason.TooBig)
        val max = ByteArray(NoteEditor.MAX_NOTE_BYTES) { 'a'.code.toByte() }
        assertEquals(tooBig, NoteEditor.apply(max + max[0], NoteEdit.Append("x")))
        assertEquals(tooBig, NoteEditor.apply(max, NoteEdit.Append("x")))
        assertNull(NoteEditor.lines(max + max[0]))
    }

    @Test
    fun `los renglones van sin BOM ni saltos, y el salto final no empieza otro`() {
        assertEquals(listOf("a", "", "b"), NoteEditor.lines("\uFEFFa\r\n\nb\n".toByteArray()))
        assertEquals(listOf("a", ""), NoteEditor.lines("a\n\n".toByteArray()))
        assertEquals(emptyList(), NoteEditor.lines(ByteArray(0)))
    }

    // --- Con notas al azar ---

    @Test
    fun `fuera de lo editado, los bytes son idénticos`() {
        val random = Random(20261224)
        val pieces = listOf("a", "ñ", "o\u0301", "\uD83D\uDE00", " ", "\t", "- [ ] ", "\n", "\r\n", "\r", "\uFEFF")
        repeat(3000) {
            val note = (1..random.nextInt(1, 30)).joinToString("") { pieces.random(random) }.toByteArray()

            val appended = edited(note, NoteEdit.Append("línea"))
            assertContentEquals(note, appended.copyOf(note.size))
            assertEquals("línea", NoteEditor.lines(appended)!!.last())

            val lines = NoteEditor.lines(note)!!
            if (lines.isEmpty()) return@repeat
            val line = random.nextInt(lines.size)
            val new = "\u0000nuevo"
            val replaced = edited(note, NoteEdit.ReplaceLine(NoteVersion.of(note), line, new))
            assertEquals(lines.toMutableList().also { it[line] = new }, NoteEditor.lines(replaced))
            // Quitando lo nuevo y poniendo lo de antes, vuelve a ser la misma nota.
            val at = String(replaced).indexOf(new)
            val back = String(replaced).replaceRange(at, at + new.length, lines[line])
            assertContentEquals(note, back.toByteArray())
        }
    }
}
