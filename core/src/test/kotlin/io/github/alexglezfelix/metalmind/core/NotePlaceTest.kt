package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** De qué renglón sale cada bloque, para editar por donde se leía. */
class NotePlaceTest {
    private fun block(document: NoteDocument, line: Int) = document.blocks[document.place(line).first]

    @Test
    fun `cada renglón lleva a su bloque`() {
        val text = "---\ntags: [a]\n---\nuno\ndos\n\n# T\ntres\n\n```\ncode\nmás\n```\ncuatro\n| a | b |\n|--|--|\n| 1 | 2 |\n\n> cita\n\n$$\nx\n$$\nfin\n"
        val document = NoteMarkdown.parse(text)
        val lines = text.split('\n')
        assertTrue((block(document, lines.indexOf("uno")) as Block.Paragraphs).rich.text.startsWith("uno"))
        assertTrue((block(document, lines.indexOf("dos")) as Block.Paragraphs).rich.text.startsWith("uno"))
        assertTrue(block(document, lines.indexOf("# T")) is Block.Heading)
        assertTrue((block(document, lines.indexOf("tres")) as Block.Paragraphs).rich.text.startsWith("tres"))
        assertTrue(block(document, lines.indexOf("code")) is Block.Code)
        assertTrue((block(document, lines.indexOf("cuatro")) as Block.Paragraphs).rich.text.startsWith("cuatro"))
        assertTrue(block(document, lines.indexOf("| 1 | 2 |")) is Block.Table)
        assertTrue((block(document, lines.indexOf("> cita")) as Block.Paragraphs).rich.text.startsWith("cita"))
        assertTrue(block(document, lines.indexOf("x")) is Block.Math)
        assertTrue((block(document, lines.indexOf("fin")) as Block.Paragraphs).rich.text.startsWith("fin"))
        for (n in document.blocks.indices) assertEquals(n, document.place(document.line(n, 0f)).first)
    }

    @Test
    fun `en un texto largo, ida y vuelta queda cerca`() {
        val document = NoteMarkdown.parse((0 until 60).joinToString("\n\n") { "párrafo $it" })
        for (line in 0 until 119) {
            val (block, fraction) = document.place(line)
            assertTrue(document.line(block, fraction) in line - 1..line, "$line")
        }
    }

    @Test
    fun `al azar, los bloques van en orden y dentro de la nota`() {
        val random = Random(9)
        val pieces = listOf("", "texto", "# T", "- a", "  - b", "> c", "```", "$$", "x$$", "| a |", "|--|", "%%", "%% a %%", "---", "![[f.png]]", "- ```", "> [!note] N")
        repeat(5_000) {
            val lines = List(random.nextInt(0, 25)) { pieces.random(random) }
            val document = NoteMarkdown.parse(lines.joinToString("\n"))
            val at = document.blocks.indices.map { document.line(it, 0f) }
            assertEquals(at.sorted(), at, "$lines")
            assertTrue(at.all { it in 0..maxOf(0, lines.size) }, "$lines")
        }
    }
}
