package io.github.alexglezfelix.metalmind.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Mirando solo unos renglones sale lo mismo que mirando la nota entera. */
class LocalEditTest {
    private val pieces = listOf("\n", "\n", "- ", "* ", "- [ ] ", "- [x] ", "**", "*", "`", "```", " ", "  ", "a", "ñ", "palabra", "😀", "#", "#ta", "[[", "[[no", "]]", "|", "\r\n")

    private fun text(random: Random) = buildString { repeat(random.nextInt(0, 25)) { append(pieces.random(random)) } }

    private fun apply(text: String, edit: LocalEdit) = Formatted(text.replaceRange(edit.start, edit.end, edit.text), edit.selectionStart, edit.selectionEnd)

    private fun everywhere(check: (String, Int, Int) -> Unit) {
        val random = Random(7)
        repeat(20_000) {
            val text = text(random)
            val a = random.nextInt(0, text.length + 1)
            val b = random.nextInt(0, text.length + 1)
            check(text, minOf(a, b), if (random.nextBoolean()) minOf(a, b) else maxOf(a, b))
        }
    }

    @Test
    fun `dar formato`() = everywhere { text, start, end ->
        for (style in Formatting.Inline.entries) {
            val whole = Formatting.inline(text, start, end, style)
            assertEquals(whole, apply(text, LocalEdits.format(text, start, end) { t, s, e -> Formatting.inline(t, s, e, style) }), "$style <$text> $start..$end")
        }
        for (block in Formatting.Block.entries) {
            val whole = Formatting.block(text, start, end, block)
            assertEquals(whole, apply(text, LocalEdits.format(text, start, end) { t, s, e -> Formatting.block(t, s, e, block) }), "$block <$text> $start..$end")
        }
    }

    @Test
    fun `Enter en una lista`() = everywhere { text, at, _ ->
        assertEquals(Formatting.newline(text, at), LocalEdits.newline(text, at)?.let { apply(text, it) }, "<$text> $at")
    }

    @Test
    fun `completar tags y links`() = everywhere { text, at, _ ->
        val link = LinkCompletion.at(text, at)
        val tag = TagCompletion.at(text, at)
        val query = LocalEdits.query(text, at)
        assertEquals(link?.prefix ?: tag?.prefix, query?.prefix, "<$text> $at")
        val whole = link?.let { LinkCompletion.accept(text, it, "nota") } ?: tag?.let { TagCompletion.accept(text, it, "nota") }
        assertEquals(whole?.let { Formatted(it.text, it.cursor, it.cursor) }, query?.let { apply(text, it.accept("nota")) }, "<$text> $at")
    }
}
