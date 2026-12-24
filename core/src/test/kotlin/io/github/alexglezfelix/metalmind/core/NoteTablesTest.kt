package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** Las tablas, con los mismos casos raros que las de Metalmind (`metalmind-syntax/src/table/tests.rs`). */
class NoteTablesTest {
    private fun table(md: String) = NoteMarkdown.parse(md).blocks.filterIsInstance<Block.Table>().single()

    private fun tables(md: String) = NoteMarkdown.parse(md).blocks.count { it is Block.Table }

    /** Cada fila con sus celdas separadas por `¦`. */
    private fun rows(md: String) = table(md).let { t -> (listOf(t.header) + t.rows).map { row -> row.joinToString("¦") { it.text } } }

    @Test
    fun `alineación por columna`() {
        val t = table("| a | b | c | d |\n|:-|:-:|-:|---|\n| 1 | 2 | 3 | 4 |")
        assertEquals(listOf(Align.Start, Align.Center, Align.End, Align.Start), t.aligns)
        assertEquals(listOf("a¦b¦c¦d", "1¦2¦3¦4"), rows("| a | b | c | d |\n|:-|:-:|-:|---|\n| 1 | 2 | 3 | 4 |"))
    }

    @Test
    fun `sin barras en los bordes`() {
        assertEquals(listOf("a¦b", "uno¦dos"), rows("a | b\n--|--\nuno | dos"))
        assertEquals(listOf("a", "x"), rows("| a |\n|---|\n| x |"))
    }

    @Test
    fun `barras que no separan`() {
        val md = "| qué | cómo |\n|---|---|\n| `a | b` | código |\n| a \\| b | escapada |\n| [[nota|alias]] | link |\n" +
            "| [[nota\\|alias]] | link |\n| $|x|$ | fórmula |\n| `c \\| d` | código |"
        assertEquals(
            listOf("qué¦cómo", "a | b¦código", "a | b¦escapada", "alias¦link", "alias¦link", "$|x|$¦fórmula", "c | d¦código"),
            rows(md),
        )
        assertEquals("nota", table(md).rows[3][0].spans.filterIsInstance<NoteLink>().single().target)
    }

    @Test
    fun `formato, links y saltos dentro de las celdas`() {
        val row = table("| a | b |\n|---|---|\n| **ojo** #tag | uno<br>dos<BR/>tres |").rows.single()
        assertEquals("ojo #tag", row[0].text)
        assertEquals(listOf(Styled(0, 3, TextStyle.Bold), TagSpan(4, 8, "tag")), row[0].spans)
        assertEquals("uno\ndos\ntres", row[1].text)
    }

    @Test
    fun `filas cortas y largas`() {
        val md = "| a | b |\n|---|--:|\n| 1 |\n| 1 | 2 | 3 |\n|  | x |"
        assertEquals(listOf("a¦b¦", "1¦¦", "1¦2¦3", "¦x¦"), rows(md))
        assertEquals(listOf(Align.Start, Align.End, Align.Start), table(md).aligns)
    }

    @Test
    fun `en una cita y en una lista`() {
        val quoted = table("> | a | b |\n> |-|-|\n> | 1 | 2 |\nfuera | de aquí")
        assertEquals(1, quoted.rows.size)
        assertEquals(1, quoted.frame.quotes.size)
        assertEquals(1, table("- ítem\n\n    | a | b |\n    |-|-|\n    | 1 | 2 |").frame.level)
        assertEquals(1, table("> | a | b |\n> |-|-|\n> | 1 | 2 |\n> > | otra | cita |").rows.size)
    }

    @Test
    fun `dónde empieza y dónde termina`() {
        assertEquals(listOf("a¦b", "1¦2"), rows("texto | suelto\n| a | b |\n|-|-|\n| 1 | 2 |\nfin\n| no | es |"))
        for (after in listOf("- ítem | x", "# título | x", "```a", "---", "1. x | y")) {
            assertEquals(1, table("| a | b |\n|-|-|\n| 1 | 2 |\n$after").rows.size, after)
        }
        assertEquals(2, tables("| a |\n|-|\n| 1 |\n\n| b |\n|-|"))
        assertEquals(1, table("| a | b |\r\n|-|-:|\r\n| 1 | 2 |\r\n").rows.size)
    }

    @Test
    fun `una tabla a medias se queda como está escrita`() {
        for (md in listOf("| a | b |", "| a | b |\n| 1 | 2 |", "| a | b |\n|-|\n| 1 | 2 |", "| a | b |\n|-|x|", "|-|-|", "|", "||\n||")) {
            val rich = (NoteMarkdown.parse(md).blocks.single() as Block.Paragraphs).rich
            assertEquals(md, rich.text)
            assertEquals(md.split('\n').size, rich.spans.count { it is Styled && it.style == TextStyle.Raw }, md)
        }
        // Escribiéndola en el escritorio: el encabezado y la separadora, todavía sin filas.
        assertEquals(listOf("a¦b"), rows("| a | b |\n|---|---|"))
        // Lo que no cierra dentro de una celda no se sale de ella.
        assertEquals(listOf("a¦b", "**x¦`y", "[z¦]("), rows("| a | b |\n|-|-|\n| **x | `y |\n| [z | ]( |"))
    }

    @Test
    fun `un comentario en una celda sigue abajo`() {
        assertEquals(listOf("a¦b", "1¦2"), rows("| a | b |\n|-|-|\n| 1 | 2%% |\noculto\n%%"))
    }
}
