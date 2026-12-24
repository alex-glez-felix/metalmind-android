package io.github.alexglezfelix.metalmind.core

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NoteMergeTest {
    @TempDir
    lateinit var dir: File

    private fun note(text: String) = assertNotNull(NoteLines.of(text.toByteArray()))

    private fun merge(base: String, mine: String, theirs: String) = NoteMerge.merge(note(base), mine, note(theirs))

    private fun joined(base: String, mine: String, theirs: String): String {
        val merged = merge(base, mine, theirs)
        assertEquals(emptyList(), merged.conflicts)
        return String(merged.bytes())
    }

    @Test
    fun `junta lo que no se toca`() {
        assertEquals("A\nb\nC\n", joined("a\nb\nc\n", "A\nb\nc\n", "a\nb\nC\n"))
        // El mismo cambio, una vez.
        assertEquals("a\nX\nc\n", joined("a\nb\nc\n", "a\nX\nc\n", "a\nX\nc\n"))
        // Los dos al final: lo del teléfono, después.
        assertEquals("a\ny\nx\n", joined("a\n", "a\nx\n", "a\ny\n"))
        assertEquals("a\ny\nx", joined("a", "a\nx", "a\ny\n"))
        assertEquals("y\nx\n", joined("", "x\n", "y\n"))
        assertEquals("a\ny\n\nx\n", joined("a\n", "a\n\nx\n", "a\ny\n"))
        // Uno borra y el otro escribe lejos.
        assertEquals("b\nc\nd\n", joined("a\nb\nc\n", "b\nc\n", "a\nb\nc\nd\n"))
    }

    @Test
    fun `choca lo que se toca`() {
        assertEquals(listOf(MergeConflict(listOf("A", "b"), listOf("a", "B"), listOf("a", "b"))), merge("a\nb\nc\n", "A\nb\nc\n", "a\nB\nc\n").conflicts)
        assertEquals(listOf(MergeConflict(listOf("x"), listOf("y"), listOf("b"))), merge("a\nb\nc\n", "a\nx\nc\n", "a\ny\nc\n").conflicts)
        // Uno borra el renglón que el otro cambió.
        assertEquals(listOf(MergeConflict(emptyList(), listOf("B"), listOf("b"))), merge("a\nb\nc\n", "a\nc\n", "a\nB\nc\n").conflicts)
    }

    @Test
    fun `en un choque se queda lo que se elija, y lo demás ya está junto`() {
        val merged = merge("1\na\nb\nc\n9\n", "1\na\nx\nc\n9\nfin\n", "UNO\na\ny\nc\n9\n")
        assertEquals(1, merged.conflicts.size)
        assertEquals("UNO\na\nx\nc\n9\nfin\n", String(merged.bytes(listOf(MergeChoice.Mine))))
        assertEquals("UNO\na\ny\nc\n9\nfin\n", String(merged.bytes(listOf(MergeChoice.Theirs))))
        assertEquals("UNO\na\nx\ny\nc\n9\nfin\n", String(merged.bytes(listOf(MergeChoice.Both))))
    }

    @Test
    fun `si los dos tocaron el frontmatter, choca entero`() {
        val base = "---\ntitle: x\nfecha: hoy\nlugar: casa\n---\ncuerpo\nfin\n"
        val mine = base.replace("title: x\n", "tags: [a]\ntitle: x\n")
        val theirs = base.replace("lugar: casa\n", "lugar: casa\ntags: [b]\n")
        assertEquals(1, merge(base, mine, theirs).conflicts.size)
        // Uno el frontmatter y el otro el cuerpo, se junta.
        assertEquals(mine.replace("fin", "FIN"), joined(base, mine, base.replace("fin", "FIN")))
        assertEquals(mine, joined(base, mine, mine))
    }

    @Test
    fun `lo no tocado queda byte a byte`() {
        val nota = "\uFEFFcafe\u0301\r\nmezcla\nsin tocar\r\n\r\nfin"
        val lines = note(nota)
        assertEquals("cafe\u0301\nmezcla\nsin tocar\n\nfin", lines.text)
        assertContentEquals(nota.toByteArray(), NoteMerge.merge(lines, lines.text, lines).bytes())
        assertEquals(nota.replace("sin tocar\r\n", "sin tocar\r\nnuevo\r\n"), String(NoteMerge.merge(lines, lines.text.replace("tocar\n", "tocar\nnuevo\n"), lines).bytes()))
        assertEquals(nota + "\r\nmás", String(NoteMerge.merge(lines, lines.text + "\nmás", lines).bytes()))
        assertEquals("a\n", String(NoteMerge.merge(note(""), "a\n", note("")).bytes()))
    }

    @Test
    fun `lo que no se puede editar`() {
        assertNull(NoteLines.of(byteArrayOf(0x61, 0xFF.toByte())))
        assertNull(NoteLines.of(ByteArray(NoteEditor.MAX_NOTE_BYTES + 1) { 'a'.code.toByte() }))
    }

    /** Una nota al azar, a veces con BOM, saltos mezclados, renglones repetidos y acentos en NFD. */
    private fun random(random: Random, unique: Boolean): String = buildString {
        if (random.nextInt(4) == 0) append('\uFEFF')
        val size = random.nextInt(0, 12)
        for (i in 0 until size) {
            append(if (unique) "base$i e\u0301" else listOf("", "a", "b", "- [ ] ", "e\u0301").random(random))
            if (i < size - 1 || random.nextBoolean()) append(if (random.nextInt(3) == 0) "\r\n" else "\n")
        }
    }

    /** Cambia renglones de [lines] al azar. Los nuevos llevan [who] y un número: no hay dos iguales. */
    private fun edit(random: Random, lines: List<NoteLine>, who: String): List<NoteLine> {
        val out = ArrayList<NoteLine>()
        var n = 0
        fun new(end: String) = NoteLine("$who${n++}", end)
        val rate = random.nextInt(2, 12)
        for (line in lines) {
            when (random.nextInt(rate * 3)) {
                0 -> continue
                1 -> out += new(line.end)
                2 -> {
                    repeat(random.nextInt(1, 4)) { out += new("\n") }
                    out += line
                }
                else -> out += line
            }
        }
        if (random.nextInt(4) == 0) repeat(random.nextInt(1, 4)) { out += new("\n") }
        if (out.isEmpty()) out += NoteLine("", "")
        // Solo el último va sin salto.
        return out.mapIndexed { i, line -> if (i == out.lastIndex) line.copy(end = "") else if (line.end.isEmpty()) line.copy(end = "\n") else line }
    }

    private class Case(val base: NoteLines, val mine: String, val theirs: NoteLines) {
        override fun toString() = "base <${base.lines}>\nmío <$mine>\nde fuera <${theirs.lines}>"
    }

    private fun cases(count: Int, unique: Boolean, test: (Case) -> Unit) {
        val random = Random(if (unique) 11 else 12)
        repeat(count) {
            val base = note(random(random, unique))
            val mine = edit(random, base.lines, "mio").joinToString("\n") { it.text }
            val theirs = NoteLines(base.bom, edit(random, base.lines, "fuera"))
            test(Case(base, mine, theirs))
        }
    }

    @Test
    fun `al azar, si solo cambia un lado sale ese lado`() {
        for (unique in listOf(true, false)) cases(20_000, unique) { case ->
            val onlyTheirs = NoteMerge.merge(case.base, case.base.text, case.theirs)
            assertContentEquals(case.theirs.bytes(), onlyTheirs.bytes(), "$case")
            val onlyMine = NoteMerge.merge(case.base, case.mine, case.base)
            assertEquals(case.mine, note(String(onlyMine.bytes())).text, "$case")
            // Los renglones que siguen, con el salto que tenían.
            if (unique) {
                val before = case.base.lines.dropLast(1).associateBy { it.text }
                for (line in note(String(onlyMine.bytes())).lines.dropLast(1)) {
                    before[line.text]?.let { assertEquals(it.end, line.end, "$case") }
                }
            }
        }
    }

    @Test
    fun `al azar, ningún renglón escrito en ninguno de los dos lados se pierde`() {
        var clean = 0
        var conflicted = 0
        for (unique in listOf(true, false)) cases(30_000, unique) { case ->
            val merged = NoteMerge.merge(case.base, case.mine, case.theirs)
            if (merged.conflicts.isEmpty()) clean++ else conflicted++
            val result = note(String(merged.bytes(merged.conflicts.map { MergeChoice.Both }))).text.split('\n')
            val count = result.groupingBy { it }.eachCount()
            for (line in case.mine.split('\n') + case.theirs.lines.map { it.text }) {
                if (line.startsWith("mio") || line.startsWith("fuera")) assertEquals(1, count[line], "$line\n$case\nsalió $result")
            }
            // Y los de cada lado siguen en su orden.
            for (who in listOf("mio" to case.mine.split('\n'), "fuera" to case.theirs.lines.map { it.text })) {
                assertEquals(who.second.filter { it.startsWith(who.first) }, result.filter { it.startsWith(who.first) }, "$case")
            }
            if (unique) {
                // Lo que ninguno quitó, tampoco falta.
                val mine = case.mine.split('\n').toSet()
                for (line in case.theirs.lines) if (line.text in mine && line.text.isNotEmpty()) assertTrue(line.text in count, "${line.text}\n$case")
                // Y lo que uno quitó no vuelve, si no choca.
                if (merged.conflicts.isEmpty()) {
                    val theirs = case.theirs.lines.map { it.text }.toSet()
                    for (line in case.base.lines) if (line.text.isNotEmpty() && (line.text !in mine || line.text !in theirs)) assertTrue(line.text !in count, "${line.text}\n$case")
                }
            }
        }
        assertTrue(clean > 5_000 && conflicted > 5_000, "$clean juntos, $conflicted con choques")
    }

    @Test
    fun `al azar, junta lo mismo que git`() {
        var same = 0
        cases(400, unique = true) { case ->
            // Para git, el mismo renglón sin salto al final es otro: aquí los tres terminan igual.
            fun ended(text: String) = text.trimEnd('\n') + "\n"
            fun file(name: String, text: String) = File(dir, name).apply { writeText(text) }
            val base = ended(case.base.text)
            val mine = ended(case.mine)
            val theirs = ended(case.theirs.text)
            val process = ProcessBuilder("git", "merge-file", "-p", "-q", file("mio", mine).path, file("base", base).path, file("fuera", theirs).path)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val output = process.inputStream.readBytes().decodeToString()
            val conflicts = process.waitFor()
            val merged = NoteMerge.merge(note(base), mine, note(theirs))
            when {
                conflicts == 0 -> {
                    same++
                    assertEquals(emptyList(), merged.conflicts, "git lo junta\n$case")
                    assertEquals(output, String(merged.bytes()), "$case")
                }
                // Lo único que git no junta y aquí sí: los dos agregan al final.
                merged.conflicts.isEmpty() -> {
                    val end = base.trimEnd('\n').substringAfterLast('\n')
                    for (side in listOf(mine, theirs)) assertTrue(side.trimEnd('\n').substringAfterLast('\n') != end, "$case")
                }
            }
        }
        assertTrue(same > 50, "$same")
    }

    @Test
    fun `lo mío que ya llegó no se repite`() {
        // Se guardó, la app murió antes de saberlo, y otro equipo siguió después.
        assertEquals("a\nmio\nfuera\n", joined("a\n", "a\nmio\n", "a\nmio\nfuera\n"))
        assertEquals("a\nmio\nfuera\nb\n", joined("a\nb\n", "a\nmio\nb\n", "a\nmio\nfuera\nb\n"))
        assertEquals("a\nfuera\nmio\nb\n", joined("a\nb\n", "a\nmio\nb\n", "a\nfuera\nmio\nb\n"))
        // En un renglón cambiado, tampoco: solo choca lo que es distinto.
        val merged = merge("a\nb\nc\n", "a\nX\nc\n", "a\nX\nfuera\nc\n")
        assertEquals("a\nX\nfuera\nc\n", String(merged.bytes(merged.conflicts.map { MergeChoice.Both })))
    }

    @Test
    fun `agregar al final, con y sin salto en cada lado`() {
        for (base in listOf("a\n", "a", "")) for (mine in listOf("mio", "mio\n", "mio\nmas")) for (theirs in listOf("fuera", "fuera\n", "\nfuera\n")) {
            fun append(text: String) = if (base.isEmpty() || base.endsWith('\n')) base + text else "$base\n$text"
            val result = joined(base, append(mine), append(theirs))
            val expected = listOf("a", "fuera", "mio", "mas").filter { it != "a" || base.isNotEmpty() }.filter { it != "mas" || "mas" in mine }
            val lines = result.split('\n').filter { it.isNotEmpty() }
            // Si lo de fuera dejó un renglón vacío en medio, no se tocan y lo mío queda antes.
            if (theirs.startsWith('\n')) assertEquals(expected.sorted(), lines.sorted()) else assertEquals(expected, lines, "<$base> <$mine> <$theirs>: <$result>")
        }
        // Quitar el salto del final no borra lo que llegó.
        assertEquals("a\nfuera", joined("a\n", "a", "a\nfuera\n").trimEnd())
    }

    @Test
    fun `Las dos en el frontmatter, clave por clave`() {
        fun both(base: String, mine: String, theirs: String): String {
            fun note(yaml: String) = "---\n$yaml---\ncuerpo\n"
            val merged = merge(note(base), note(mine), note(theirs))
            assertEquals(1, merged.conflicts.size)
            return String(merged.bytes(listOf(MergeChoice.Both))).removePrefix("---\n").removeSuffix("---\ncuerpo\n")
        }
        val base = "title: x\ntags:\n  - a\n# nota\nfecha: hoy\n"
        assertEquals("title: y\ntags:\n  - a\n  - b\n# nota\nfecha: hoy\n", both(base, base.replace("- a\n", "- a\n  - b\n"), base.replace("title: x", "title: y")))
        // La misma clave: la de aquí vale, y la otra no se pierde.
        assertEquals("title: mio\n# title: suyo\ntags:\n  - a\n# nota\nfecha: hoy\n", both(base, base.replace("title: x", "title: mio"), base.replace("title: x", "title: suyo")))
        // Una quitada aquí y otra allá.
        assertEquals("tags:\n  - a\n# nota\n", both(base, base.replace("title: x\n", ""), base.replace("fecha: hoy\n", "")))
        // Lo que no se entiende no deja claves repetidas.
        assertEquals("  raro\na: 1\n# a: 2\n", both("a: 0\n", "  raro\na: 1\n", "a: 2\n"))
    }

    @Test
    fun `una nota enorme cambiada entera no se atora`() {
        val old = List(60_000) { "renglón $it" }
        val new = List(60_000) { if (it % 2 == 0) "otro $it" else "renglón $it" }
        val start = System.nanoTime()
        assertEquals(new.joinToString("\n"), joined(old.joinToString("\n"), new.joinToString("\n"), old.joinToString("\n")))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5000)
    }
}
