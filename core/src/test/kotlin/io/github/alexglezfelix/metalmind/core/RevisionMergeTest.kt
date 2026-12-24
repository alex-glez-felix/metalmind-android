package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** De la revisión independiente del editor (tmp/revision-editor), sin cambios: lo que toca a la mezcla. */
class RevisionMergeTest {
    private fun lines(text: String) = assertNotNull(NoteLines.of(text.toByteArray()))
    private fun merge(base: String, mine: String, theirs: String) = NoteMerge.merge(lines(base), mine, lines(theirs))

    @Test
    fun `H4 los dos agregan al final y aquí sin salto, se juntan`() {
        // Lo normal al escribir en el teléfono: no se teclea Enter después del último renglón.
        assertEquals(emptyList(), merge("a\n", "a\nmio", "a\nfuera\n").conflicts)
    }

    @Test
    fun `H6 pegar texto con saltos de Windows no mete retornos de carro`() {
        val results = listOf("a\nb\n", "a\r\nb\r\n").map { note ->
            String(NoteMerge.merge(lines(note), "a\nx\r\ny\r\nb\n", lines(note)).bytes()).replace("\r", "CR ").replace("\n", "LF ")
        }
        assertEquals(listOf("aLF xLF yLF bLF ", "aCR LF xCR LF yCR LF bCR LF "), results)
    }

    @Test
    fun `H8 Las dos en el frontmatter no deja claves repetidas`() {
        val base = "---\ntitle: x\nfecha: hoy\n---\ncuerpo\n"
        val merged = merge(base, base.replace("fecha", "tags: [a]\nfecha"), base.replace("title: x", "title: y"))
        val yaml = Frontmatter.split(String(merged.bytes(merged.conflicts.map { MergeChoice.Both })))!!.yaml
        val keys = yaml.lines().filter { ':' in it }.map { it.substringBefore(':') }
        assertEquals(keys.distinct(), keys, yaml)
    }
}
