package io.github.alexglezfelix.metalmind.core

import io.github.alexglezfelix.metalmind.core.Formatting.Block
import io.github.alexglezfelix.metalmind.core.Formatting.Inline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Los textos llevan la selección marcada con `«` y `»`, o el cursor con `|`. */
class FormattingTest {
    private fun parse(marked: String): Formatted {
        if ('|' in marked) {
            val at = marked.indexOf('|')
            return Formatted(marked.removeRange(at, at + 1), at, at)
        }
        val s = marked.indexOf('«')
        val e = marked.indexOf('»') - 1
        return Formatted(marked.replace("«", "").replace("»", ""), s, e)
    }

    private fun show(f: Formatted): String =
        if (f.start == f.end) f.text.substring(0, f.start) + "|" + f.text.substring(f.start)
        else f.text.substring(0, f.start) + "«" + f.text.substring(f.start, f.end) + "»" + f.text.substring(f.end)

    private fun inline(marked: String, style: Inline) = parse(marked).let { show(Formatting.inline(it.text, it.start, it.end, style)) }

    private fun block(marked: String, kind: Block) = parse(marked).let { show(Formatting.block(it.text, it.start, it.end, kind)) }

    @Test
    fun `negrita, cursiva y código envuelven la selección`() {
        assertEquals("una **«idea»** suelta", inline("una «idea» suelta", Inline.BOLD))
        assertEquals("una *«idea»* suelta", inline("una «idea» suelta", Inline.ITALIC))
        assertEquals("usa `«cargo test»`", inline("usa «cargo test»", Inline.CODE))
    }

    @Test
    fun `sin los espacios de los bordes`() {
        assertEquals("una **«idea»** suelta", inline("una« idea »suelta", Inline.BOLD))
        assertEquals("**«x»** ", inline("«x »", Inline.BOLD))
    }

    @Test
    fun `repetir quita el formato, con las marcas fuera o dentro de la selección`() {
        assertEquals("una «idea»", inline("una **«idea»**", Inline.BOLD))
        assertEquals("una «idea»", inline("una «**idea**»", Inline.BOLD))
        assertEquals("«idea»", inline("*«idea»*", Inline.ITALIC))
        assertEquals("«idea»", inline("`«idea»`", Inline.CODE))
    }

    @Test
    fun `negrita y cursiva se combinan`() {
        assertEquals("***«x»***", inline("**«x»**", Inline.ITALIC))
        assertEquals("***«x»***", inline("*«x»*", Inline.BOLD))
        assertEquals("*«x»*", inline("***«x»***", Inline.BOLD))
        assertEquals("**«x»**", inline("***«x»***", Inline.ITALIC))
    }

    @Test
    fun `sin selección, el par de marcas, salir de él y quitarlo vacío`() {
        assertEquals("ver **|**", inline("ver |", Inline.BOLD))
        assertEquals("ver **hola**|", inline("ver **hola|**", Inline.BOLD))
        assertEquals("ver |", inline("ver **|**", Inline.BOLD))
        assertEquals("*|*", inline("|", Inline.ITALIC))
        assertEquals("`x`| y", inline("`x|` y", Inline.CODE))
    }

    @Test
    fun `código de varias líneas va en un bloque`() {
        assertEquals("antes\n```\n«a\nb»\n```\ndespués", inline("antes\n«a\nb»\ndespués", Inline.CODE))
        assertEquals("x \n```\n«a\nb»\n```", inline("x «a\nb»", Inline.CODE))
    }

    @Test
    fun `lista y checkbox en el renglón del cursor`() {
        assertEquals("- comprar| pan", block("comprar| pan", Block.LIST))
        assertEquals("- [ ] |comprar", block("|comprar", Block.CHECKBOX))
        assertEquals("uno\n  - [ ] dos|\ntres", block("uno\n  dos|\ntres", Block.CHECKBOX))
        assertEquals("- |", block("|", Block.LIST))
    }

    @Test
    fun `repetir quita la marca`() {
        assertEquals("compr|ar", block("- compr|ar", Block.LIST))
        assertEquals("compr|ar", block("- [x] compr|ar", Block.CHECKBOX))
        assertEquals("|", block("- |", Block.LIST))
        assertEquals("|", block("- [ ] |", Block.CHECKBOX))
    }

    @Test
    fun `lista y checkbox se cambian uno por otro`() {
        assertEquals("- [ ] pa|n", block("- pa|n", Block.CHECKBOX))
        assertEquals("- pa|n", block("- [ ] pa|n", Block.LIST))
        assertEquals("pa|n", block("* pa|n", Block.LIST))
    }

    @Test
    fun `al final de un elemento empieza otro`() {
        assertEquals("- [ ] pan\n- [ ] |", block("- [ ] pan|", Block.CHECKBOX))
        assertEquals("  - pan\n  - |\nleche", block("  - pan|\nleche", Block.LIST))
    }

    @Test
    fun `varias líneas, todas o ninguna, sin contar las vacías`() {
        assertEquals("- «uno\n\n- dos»", block("«uno\n\ndos»", Block.LIST))
        assertEquals("«uno\n\ndos»", block("- «uno\n\n- dos»", Block.LIST))
        assertEquals("- [ ] «uno\n- [x] dos»", block("«uno\n- [x] dos»", Block.CHECKBOX))
        // La selección que acaba al inicio de un renglón no lo toca.
        assertEquals("- «uno\n»dos", block("«uno\n»dos", Block.LIST))
    }

    @Test
    fun `Enter sigue la lista`() {
        assertEquals("- pan\n- |", newline("- pan\n|"))
        assertEquals("  - [x] pan\n  - [ ] |", newline("  - [x] pan\n|"))
        assertEquals("- pan\n- |leche", newline("- pan\n|leche"))
    }

    @Test
    fun `Enter en un elemento vacío termina la lista`() {
        assertEquals("- pan\n|", newline("- pan\n- \n|"))
        assertEquals("- pan\n|", newline("- pan\n- [ ] \n|"))
    }

    @Test
    fun `Enter fuera de una lista no hace nada`() {
        assertNull(parse("pan\n|").let { Formatting.newline(it.text, it.start) })
        assertNull(parse("- pan|").let { Formatting.newline(it.text, it.start) })
    }

    private fun newline(marked: String) = parse(marked).let { show(Formatting.newline(it.text, it.start)!!) }

    @Test
    fun `solo un Enter sigue la lista`() {
        assertEquals(Formatted("- pan\n- ", 8, 8), Formatting.typedNewline("- pan", 5, 5, "- pan\n", 6))
        // Enter con texto seleccionado lo reemplaza.
        assertEquals(Formatted("- pan\n- ", 8, 8), Formatting.typedNewline("- pan leche", 5, 11, "- pan\n", 6))
        // Pegar varias líneas, o cualquier otro cambio, no.
        assertNull(Formatting.typedNewline("- pan", 5, 5, "- pan\nx", 7))
        assertNull(Formatting.typedNewline("- pan", 5, 5, "- pa\n", 5))
        assertNull(Formatting.typedNewline("- pan", 5, 5, "- pan", 5))
    }

    @Test
    fun `Enter en una lista con números pone el que sigue`() {
        fun enter(text: String) = Formatting.newline("$text\n", text.length + 1)?.text
        assertEquals("1. uno\n2. ", enter("1. uno"))
        assertEquals("  9) nueve\n  10) ", enter("  9) nueve"))
        assertEquals("3. [x] hecho\n4. [ ] ", enter("3. [x] hecho"))
        // Vacío, la termina.
        assertEquals("1. uno\n", enter("1. uno\n2. "))
        // En medio de un renglón, lo que sigue pasa al nuevo; los demás números quedan como estén.
        assertEquals("1. uno\n2.  dos\n2. tres", Formatting.newline("1. uno\n dos\n2. tres", 7)?.text)
        for (no in listOf("1.uno", "2024", "3.5 kg", "123456789. x", "a 1. b")) assertNull(enter(no), no)
    }

    @Test
    fun `Enter que además corrige la palabra a medias sigue la lista`() {
        // El teclado en pantalla cambia "lehce" por "leche" y escribe el salto de una vez.
        assertEquals(Formatted("- leche\n- ", 10, 10), Formatting.typedNewline("- lehce", 7, 7, "- leche\n", 8, composing = 2))
        assertEquals(Formatted("- [ ] té\n- [ ] \nfin", 15, 15), Formatting.typedNewline("- [ ] te\nfin", 8, 8, "- [ ] té\n\nfin", 9, composing = 6))
        // La palabra a medias sin cambios, y una que solo se alarga.
        assertEquals(Formatted("- pan\n- ", 8, 8), Formatting.typedNewline("- pan", 5, 5, "- pan\n", 6, composing = 2))
        assertEquals(Formatted("- panes\n- ", 10, 10), Formatting.typedNewline("- pane", 6, 6, "- panes\n", 8, composing = 2))
        // Sin palabra a medias es pegar un renglón; con dos saltos, también.
        assertNull(Formatting.typedNewline("- lehce", 7, 7, "- leche\n", 8))
        assertNull(Formatting.typedNewline("- pan", 5, 5, "- a\nb\n", 6, composing = 2))
        // Cambió algo antes de la palabra, o después del cursor.
        assertNull(Formatting.typedNewline("- pan", 5, 5, "* pan\n", 6, composing = 2))
        assertNull(Formatting.typedNewline("- pan x", 5, 5, "- pan\n y", 6, composing = 2))
        // Corregir sin Enter no toca nada.
        assertNull(Formatting.typedNewline("- lehce", 7, 7, "- leche", 7, composing = 2))
    }

    @Test
    fun `confirmar lo que se pegó desde el teclado no es un Enter`() {
        // Gboard deja a medias el renglón pegado, con su salto, y después lo da por terminado sin cambiar nada (#54).
        assertNull(Formatting.typedNewline("- ", 2, 2, "- solo\n", 7))
        assertNull(Formatting.typedNewline("- solo\n", 7, 7, "- solo\n", 7, composing = 2))
        assertNull(Formatting.typedNewline("- [ ] solo\nfin", 11, 11, "- [ ] solo\nfin", 11, composing = 6))
        assertNull(Formatting.typedNewline("1. solo\n", 8, 8, "1. solos\n", 9, composing = 3))
        // Con lo pegado sin salto, Enter sí la sigue.
        assertEquals(Formatted("- solo\n- ", 9, 9), Formatting.typedNewline("- solo", 6, 6, "- solo\n", 7, composing = 2))
        // Enter en vez de varios renglones seleccionados.
        assertEquals(Formatted("- a\n- ", 6, 6), Formatting.typedNewline("- a\nb\nc", 3, 7, "- a\n", 4))
    }

    @Test
    fun `quitar marcas por dentro no empareja dos spans distintos`() {
        assertEquals("«a y b»", inline("«**a** y **b**»", Inline.BOLD))
        assertEquals("«a y b»", inline("«*a* y *b*»", Inline.ITALIC))
        assertEquals("«a y b»", inline("«`a` y `b`»", Inline.CODE))
        // Las de fuera tienen que ser un par: aquí son el cierre de una y la apertura de otra.
        assertEquals("*a**«x»**b*", inline("*a*«x»*b*", Inline.ITALIC))
    }

    @Test
    fun `sin selección, una marca que abre otro span no se salta`() {
        assertEquals("**|****foo**", inline("|**foo**", Inline.BOLD))
        assertEquals("x `|``y`", inline("x |`y`", Inline.CODE))
        assertEquals("**a** **|**", inline("**a** |", Inline.BOLD))
    }

    @Test
    fun `el bloque de código se quita repitiendo`() {
        val once = Formatting.inline("a\nb", 0, 3, Inline.CODE)
        assertEquals(Formatted("```\na\nb\n```", 4, 7), once)
        assertEquals(Formatted("a\nb", 0, 3), Formatting.inline(once.text, once.start, once.end, Inline.CODE))
        assertEquals("x\n«a\nb»\ny", inline("x\n«```kotlin\na\nb\n```»\ny", Inline.CODE))
    }

    @Test
    fun `tocar otra vez en el elemento nuevo lo borra`() {
        assertEquals("- a\n- |", block("- a|", Block.LIST))
        assertEquals("- a|", block("- a\n- |", Block.LIST))
        assertEquals("- [ ] a|", block("- [ ] a\n- [ ] |", Block.CHECKBOX))
        // Sin un elemento antes, solo se quita la marca.
        assertEquals("a\n|", block("a\n- |", Block.LIST))
    }

    @Test
    fun `la viñeta se conserva y una línea horizontal no es lista`() {
        assertEquals("* a\n* |", newline("* a\n|"))
        assertEquals("+ [ ] a\n+ [ ] |", block("+ [ ] a|", Block.CHECKBOX))
        assertNull(parse("* * *\n|").let { Formatting.newline(it.text, it.start) })
        assertEquals("- * * *|", block("* * *|", Block.LIST))
    }

    @Test
    fun `fin de línea CRLF`() {
        assertEquals("- a\r\n|", newline("- a\r\n- \r\n|"))
    }
}
