package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditHistoryTest {
    /** Un campo de texto que le cuenta todo a la historia. */
    private class Field(var text: String) {
        val history = EditHistory()
        var time = 0L

        fun replace(at: Int, end: Int, new: String, joined: Boolean = false) {
            history.edited(at, text.substring(at, end), new, time, joined)
            text = text.replaceRange(at, end, new)
        }

        fun type(s: String) = s.forEach { replace(text.length, text.length, it.toString()); time += 100 }

        private fun apply(edits: List<LocalEdit>) = edits.forEach { text = text.replaceRange(it.start, it.end, it.text) }
        fun undo() = apply(history.undo())
        fun redo() = apply(history.redo())
    }

    @Test
    fun `lo escrito se deshace por palabras`() {
        val field = Field("")
        field.type("hola mundo ñu")
        val seen = generateSequence { if (field.history.canUndo) field.apply { undo() }.text else null }.toList()
        assertEquals(listOf("hola mundo ", "hola ", ""), seen)
        repeat(2) { field.redo() }
        assertEquals("hola mundo ", field.text)
        // Escribir otra cosa olvida lo que se podía rehacer.
        field.type("x")
        assertTrue(!field.history.canRedo)
        field.undo()
        assertEquals("hola mundo ", field.text)
    }

    @Test
    fun `una pausa, un Enter o un pegado son otro paso, y la viñeta va con su Enter`() {
        val field = Field("- a")
        field.type("b")
        field.time += 5_000
        field.type("c")
        field.replace(5, 5, "\n")
        field.replace(6, 6, "- ", joined = true)
        field.replace(8, 8, "pegado de varias palabras")
        val seen = generateSequence { if (field.history.canUndo) field.apply { undo() }.text else null }.toList()
        assertEquals(listOf("- abc\n- ", "- abc", "- ab", "- a"), seen)
    }

    @Test
    fun `el teclado que cambia la palabra entera cuenta como letras`() {
        val field = Field("")
        for (word in listOf("h", "ho", "hol", "hola")) {
            field.replace(0, field.text.length, word)
            field.time += 100
        }
        field.undo()
        assertEquals("", field.text)
    }

    @Test
    fun `al azar, deshacer todo vuelve al principio y rehacer todo al final`() {
        val random = Random(5)
        repeat(2_000) {
            val field = Field("texto inicial\ncon renglones\n")
            val first = field.text
            repeat(random.nextInt(1, 40)) {
                val at = random.nextInt(0, field.text.length + 1)
                val end = random.nextInt(at, minOf(field.text.length, at + 4) + 1)
                val new = listOf("", "a", " ", "\n", "palabra", "ñ😀").random(random)
                field.replace(at, end, new, joined = random.nextInt(6) == 0)
                field.time += random.nextLong(0, 3_000)
            }
            val last = field.text
            while (field.history.canUndo) field.undo()
            assertEquals(first, field.text)
            while (field.history.canRedo) field.redo()
            assertEquals(last, field.text)
        }
    }

    @Test
    fun `no crece sin fin`() {
        val field = Field("")
        repeat(600) { field.replace(0, field.text.length, "x${it}y".repeat(1000)) }
        var steps = 0
        while (field.history.canUndo) {
            field.undo()
            steps++
        }
        assertTrue(steps in 100..500, "$steps")
    }
}
