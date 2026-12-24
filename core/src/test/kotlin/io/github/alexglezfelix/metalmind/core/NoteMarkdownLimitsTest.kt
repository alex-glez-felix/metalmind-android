package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Notas enormes y rotas: nunca falla, y tarda en proporción a lo que mide. */
class NoteMarkdownLimitsTest {
    private fun millis(md: String): Long {
        val started = System.nanoTime()
        NoteMarkdown.parse(md)
        return (System.nanoTime() - started) / 1_000_000
    }

    @Test
    fun `una nota de tres megas`() {
        val part = """
            ## Sección
            Un párrafo con **negrita**, [[otra nota|un link]], `código` y ${'$'}x^2${'$'} por ${'$'}20.

            - uno
              - [ ] dos
            > [!note] Aviso
            > con texto

            | a | b |
            |---|--:|
            | 1 | 2 |

            ```kotlin
            val x = 1
            ```

        """.trimIndent()
        val md = part.repeat(3_000_000 / part.length)
        val took = millis(md)
        assertTrue(took < 15_000, "tardó $took ms")
        val blocks = NoteMarkdown.parse(md).blocks
        assertEquals(3_000_000 / part.length, blocks.count { it is Block.Table })
    }

    @Test
    fun `una línea larguísima de algo que nunca cierra`() {
        for (piece in listOf("$5 ", "[a ", "(a [", "<b ", "*a ", "**a _b ", "`a ``b ", "http ", "~~a ", "==a ", "$$ ", "![", "%", "\\", "| ")) {
            val took = millis(piece.repeat(100_000 / piece.length))
            assertTrue(took < 3_000, "«$piece» tardó $took ms")
        }
    }

    @Test
    fun `miles de líneas de algo que nunca cierra`() {
        for (line in listOf("$$ x", "> $$", "| a | b |", "- - x", "```a`b", "[[a", "%", "> > x", "|-|-|")) {
            val took = millis("$line\n".repeat(20_000))
            assertTrue(took < 3_000, "«$line» tardó $took ms")
        }
    }

    @Test
    fun `un texto larguísimo va en varios bloques`() {
        val blocks = NoteMarkdown.parse("renglón\n".repeat(1000)).blocks
        assertTrue(blocks.size in 20..30, "${blocks.size}")
        assertEquals(1000, NoteDocument(blocks).lines().count())
        // Las líneas en blanco entre dos pedazos no se pierden.
        val spaced = NoteMarkdown.parse(("a\n".repeat(40) + "\n").repeat(3)).blocks
        assertEquals(3 * 41 - 1, NoteDocument(spaced).lines().count())
    }

    @Test
    fun `sin cerrar, a medias o al azar, nunca falla`() {
        val pieces = listOf(
            "```", "~~~", "`", "``", "$", "$$", "|", "|-|", ":-:", "> ", "- ", "- [ ] ", "1. ", "# ", "[[", "]]", "![[", "](", "[", ")",
            "**", "_", "==", "~~", "%%", "<", ">", "<br>", "https://a.b", "#tag", "\\", "\n", "\n", "\n\n", " ", "    ", "\t", "\r\n", "é", "🎉", "a", "b c", "---", "[!tip]", "---\n",
        )
        val random = Random(20261224)
        repeat(20_000) { n ->
            val md = buildString { repeat(random.nextInt(1, 30)) { append(pieces.random(random)) } }
            try {
                for (line in NoteMarkdown.parse(md).lines()) {
                    for (span in line.spans) assertTrue(span.start in 0..span.end && span.end <= line.text.length, "$span")
                }
            } catch (e: Throwable) {
                throw AssertionError("con el caso $n: «$md»", e)
            }
        }
    }
}
