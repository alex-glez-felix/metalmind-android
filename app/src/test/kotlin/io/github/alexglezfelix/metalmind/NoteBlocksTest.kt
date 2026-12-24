package io.github.alexglezfelix.metalmind

import io.github.alexglezfelix.metalmind.core.Block
import io.github.alexglezfelix.metalmind.core.NoteMarkdown
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoteBlocksTest {
    private fun widths(viewport: Int, cap: Int, vararg natural: Int) = TableWidths.fit(natural, viewport, IntArray(natural.size) { cap })

    @Test
    fun `una tabla que cabe mide lo suyo`() {
        assertContentEquals(intArrayOf(50, 300), widths(400, 200, 50, 300))
    }

    @Test
    fun `si no cabe, solo se acortan las columnas anchas`() {
        // Lo que sobra de la pantalla vuelve a la ancha.
        assertContentEquals(intArrayOf(50, 350), widths(400, 200, 50, 900))
        assertContentEquals(intArrayOf(210, 290), widths(500, 200, 210, 900))
        // Sin sitio, se desplaza de lado.
        assertContentEquals(intArrayOf(200, 200, 150), widths(400, 200, 500, 500, 150))
    }

    @Test
    fun `el ancho repartido nunca pasa de la pantalla ni del natural`() {
        for (viewport in 100..1200 step 37) {
            val natural = intArrayOf(80, 420, 950, 210)
            val fit = widths(viewport, 200, *natural)
            assertTrue(fit.indices.all { fit[it] <= natural[it] })
            if (fit.indices.any { fit[it] > minOf(natural[it], 200) }) assertTrue(fit.sum() <= viewport)
        }
    }

    @Test
    fun `el código y las tablas largas van en pedazos`() {
        val code = NoteMarkdown.parse("```\n" + "x\n".repeat(450) + "```").blocks
        assertEquals(listOf(0 to 200, 200 to 400, 400 to 450), notePieces(code).map { it.from to it.to })
        assertEquals(listOf(false, false, true), notePieces(code).map { it.last })
        val table = NoteMarkdown.parse("|a|\n|-|\n" + "|1|\n".repeat(41)).blocks
        assertEquals(listOf(0 to 40, 40 to 41), notePieces(table).map { it.from to it.to })
        // Cada bloque se encuentra aunque los de antes vayan partidos.
        val mixed = notePieces(code + table + NoteMarkdown.parse("# Fin").blocks)
        assertEquals(listOf(0, 3, 5), pieceStarts(mixed))
        assertEquals(1, notePieces(NoteMarkdown.parse("|a|\n|-|").blocks).size)
        assertTrue(notePieces(NoteMarkdown.parse("texto").blocks).single().block is Block.Paragraphs)
    }
}
