package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NoteAppenderTest {
    @TempDir
    lateinit var dir: File

    /** Los borradores, que también se cortan. Lo que se guardó sigue ahí al volver a abrir. */
    private class Drafts(private val disk: Disk) : AppendDrafts {
        val texts = HashMap<String, String>()
        override fun load(note: String) = texts[note].orEmpty()
        override fun save(note: String, text: String) {
            disk.before(disk.steps++)
            if (text.isEmpty()) texts.remove(note) else texts[note] = text
            disk.before(disk.steps++)
        }
    }

    private fun appender(disk: Disk, drafts: Drafts) = NoteAppender(NoteWriter(disk, CutJournal(dir, disk)), drafts)

    private fun clean() = dir.listFiles().orEmpty().forEach { it.delete() }

    /** Corre [test] con un corte en cada paso, hasta que ninguno la alcanza. */
    private fun everyCut(cut: (Int) -> Throwable, test: (Disk, Drafts, died: Boolean, result: AppendResult?) -> Unit): Int {
        var at = 0
        while (true) {
            clean()
            val disk = Disk { if (it == at) throw cut(it) }.apply { text = "uno\ndos" }
            val drafts = Drafts(disk).apply { texts[NOTE] = "tres\ncuatro" }
            val result = runCatching { appender(disk, drafts).append(NOTE, "tres\ncuatro") }
            val reached = disk.steps > at
            disk.before = {}
            test(disk, drafts, result.exceptionOrNull() is Killed, result.getOrNull())
            if (!reached) return at
            at++
        }
    }

    @Test
    fun `agrega y olvida el borrador`() {
        val disk = Disk().apply { text = "uno" }
        val drafts = Drafts(disk).apply { texts[NOTE] = "dos" }
        assertEquals(AppendResult.Saved, appender(disk, drafts).append(NOTE, "dos"))
        assertEquals("uno\ndos\n", disk.text)
        assertEquals(emptyMap(), drafts.texts)
        assertEquals(emptyList(), dir.listFiles().orEmpty().toList())
    }

    @Test
    fun `si muere en cualquier paso, al volver está una vez o sigue escrito, nunca las dos cosas ni ninguna`() {
        val cuts = everyCut({ Killed() }) { disk, drafts, died, _ ->
            if (!died) return@everyCut
            val again = appender(disk, drafts)
            for (lost in again.interrupted { true }) {
                assertEquals(Interrupted.State.NotApplied, lost.state)
                again.release(lost)
            }
            assertEquals(emptyList(), again.interrupted { true })
            val draft = drafts.load(NOTE)
            when (disk.text) {
                DONE -> assertEquals("", draft)
                "uno\ndos" -> assertEquals("tres\ncuatro", draft)
                else -> error("<${disk.text}>")
            }
            // Y al volver a tocar guardar, está una sola vez.
            if (draft.isNotEmpty()) assertEquals(AppendResult.Saved, again.append(NOTE, draft))
            assertEquals(DONE, disk.text)
        }
        assertTrue(cuts > 20, "$cuts cortes")
    }

    @Test
    fun `si algo falla en cualquier paso, repetir no lo pierde ni lo agrega dos veces`() {
        everyCut({ IOException("disco") }) { disk, drafts, _, result ->
            if (result == null) return@everyCut // El borrador no se pudo ni guardar.
            if (result != AppendResult.Saved) assertEquals("tres\ncuatro", drafts.load(NOTE), "$result")
            if (result != AppendResult.Saved) assertEquals(AppendResult.Saved, appender(disk, drafts).append(NOTE, "tres\ncuatro"))
            assertEquals(DONE, disk.text)
        }
    }

    @Test
    fun `la nota que cambió por fuera conserva lo suyo y lo agregado`() {
        val disk = Disk().apply { text = "uno" }
        var changed = false
        disk.before = {
            if (it == 3 && !changed) {
                changed = true
                disk.text = "uno y más"
            }
        }
        val drafts = Drafts(disk)
        val result = appender(disk, drafts).append(NOTE, "dos")
        disk.before = {}
        assertTrue(changed)
        if (result == AppendResult.Saved) {
            assertEquals("uno y más\ndos\n", disk.text)
        } else {
            assertEquals("uno y más" to "dos", disk.text to drafts.load(NOTE))
        }
    }

    @Test
    fun `reemplazada en cualquier punto, no se pierde lo de fuera ni lo escrito`() {
        var at = 0
        while (true) {
            clean()
            val disk = Disk().apply { text = "uno" }
            disk.before = { if (it == at) disk.text = "de fuera" }
            val drafts = Drafts(disk)
            val result = appender(disk, drafts).append(NOTE, "dos")
            val reached = disk.steps > at
            disk.before = {}
            if (!reached) break
            val text = disk.text!!
            assertTrue("de fuera" in text, "corte $at: <$text>")
            // Si la reemplazan ya guardada y comprobada, eso es de quien la reemplazó.
            if (result != AppendResult.Saved) assertTrue("dos" in text || drafts.load(NOTE) == "dos", "corte $at: $result <$text>")
            assertEquals(emptyList(), appender(disk, drafts).interrupted { true })
            at++
        }
    }

    @Test
    fun `una nota borrada no vuelve, y lo escrito sigue`() {
        val disk = Disk()
        val drafts = Drafts(disk)
        assertEquals(AppendResult.Gone, appender(disk, drafts).append(NOTE, "dos"))
        assertEquals(null to "dos", disk.text to drafts.load(NOTE))
    }

    @Test
    fun `lo que quedó de antes no tapa lo nuevo, y se puede olvidar`() {
        val disk = Disk().apply { text = "uno" }
        val drafts = Drafts(disk).apply { texts[NOTE] = "nuevo" }
        val journal = FileEditJournal(dir)
        journal.put(PendingEdit(NOTE, "viejo", "uno".toByteArray(), "uno\nviejo\n".toByteArray()))
        val appender = appender(disk, drafts)
        val lost = appender.interrupted { true }.single()
        assertEquals(emptyList(), appender.interrupted { false })
        appender.release(lost)
        assertEquals("viejo\nnuevo", drafts.load(NOTE))
        journal.put(PendingEdit(NOTE, "viejo\nnuevo", "uno".toByteArray(), "x".toByteArray()))
        appender.forget(lost.copy(text = "viejo\nnuevo"))
        assertEquals("" to emptyList(), drafts.load(NOTE) to appender.interrupted { true })
        assertEquals("uno", disk.text)
    }

    @Test
    fun `un borrador no se escribe encima de lo que no se leyó`() {
        val disk = Disk()
        val drafts = Drafts(disk)
        // Nadie más escribió.
        assertEquals("uno", drafts.change(NOTE, "", "uno"))
        // Quien leyó antes de eso no lo pisa: suma lo suyo, y vacío no suma nada.
        assertEquals("uno\ndos", drafts.change(NOTE, "", "dos"))
        assertEquals("uno\ndos", drafts.change(NOTE, "", ""))
        // Ya se agregó a la nota: solo queda lo que se escribió después.
        drafts.texts[NOTE] = ""
        assertEquals("y más", drafts.change(NOTE, "uno\ndos", "uno\ndos\ny más"))
        assertEquals("y más", drafts.load(NOTE))
        // Un renglón que está dentro de otra palabra no es el mismo.
        drafts.texts[NOTE] = "así"
        assertEquals("así\nsí", drafts.change(NOTE, "", "sí"))
    }

    @Test
    fun `si dijo que no se agregó y sí quedó, seguir escribiendo no lo repite`() {
        var told = 0
        for (at in 0..60) for (lasts in 1..4) {
            clean()
            val disk = Disk().apply { text = "a\n" }
            // Aquí solo falla el almacenamiento de las notas.
            val drafts = Drafts(Disk())
            disk.before = { if (it in at until at + lasts) throw IOException("EIO") }
            val appender = NoteAppender(NoteWriter(disk, FileEditJournal(dir)), drafts)
            val first = runCatching { appender.append(NOTE, "leche") }.getOrNull()
            disk.before = {}
            if (first !is AppendResult.NotSaved) continue
            told++
            // Se siguió en el mismo renglón, o en otro.
            val text = if (lasts % 2 == 0) "leche\npan" else "leche entera"
            assertEquals(AppendResult.Saved, appender.append(NOTE, text), "$at+$lasts")
            assertEquals("a\n$text\n", disk.text, "$at+$lasts")
        }
        assertTrue(told > 20, "$told")
    }

    /** Otro equipo cambia la nota, sin quitar nada, antes de que la app se vuelva a abrir. */
    private fun outside(disk: Disk) { disk.text = "de fuera\n" + disk.text }

    private fun count(disk: Disk, line: String) = disk.text!!.split('\n').count { it == line }

    @Test
    fun `lo que sí quedó no se agrega otra vez aunque otro equipo cambie la nota`() {
        for (cut in listOf<(Int) -> Throwable>({ Killed() }, { IOException("disco") })) everyCut(cut) { disk, drafts, _, _ ->
            // Una nota partida que además cambia otro: ahí no se sabe, y se pregunta.
            if (disk.text != "uno\ndos" && disk.text != DONE) return@everyCut
            val landed = disk.text == DONE
            outside(disk)
            val again = appender(disk, drafts)
            for (lost in again.interrupted { true }) {
                assertTrue(!landed, "pregunta por algo que está: ${lost.state} <${disk.text}>")
                again.release(lost)
            }
            assertEquals(emptyList(), again.interrupted { true })
            // Lo que siga por agregar, se agrega; y después algo más.
            val draft = drafts.load(NOTE)
            if (draft.isNotEmpty()) assertEquals(AppendResult.Saved, again.append(NOTE, draft))
            assertEquals(AppendResult.Saved, again.append(NOTE, "cinco"))
            for (line in listOf("de fuera", "uno", "dos", "tres", "cuatro", "cinco")) assertEquals(1, count(disk, line), "$line en <${disk.text}>")
        }
    }

    /** La nota con «dos» ya agregado, y todavía anotado como si no se supiera. */
    private fun unknown(before: String = "uno\n", added: String = "dos", draft: String = added): Pair<Disk, Drafts> {
        clean()
        val disk = Disk().apply { text = before }
        val drafts = Drafts(disk)
        val after = "$before$added\n"
        CutJournal(dir, disk).put(PendingEdit(NOTE, added, before.toByteArray(), after.toByteArray(), PendingEdit.Kind.Append))
        disk.text = after
        drafts.texts[NOTE] = draft
        return disk to drafts
    }

    @Test
    fun `al seguir escribiendo va solo lo nuevo`() {
        val (disk, drafts) = unknown(draft = "dos\ntres")
        outside(disk)
        assertEquals(AppendResult.Saved, appender(disk, drafts).append(NOTE, "dos\ntres"))
        assertEquals("de fuera\nuno\ndos\ntres\n", disk.text)
        assertEquals("", drafts.load(NOTE))
    }

    @Test
    fun `si no se sabe, no se quita nada de lo escrito`() {
        // Se siguió en el mismo renglón.
        unknown(draft = "dos y medio").let { (disk, drafts) ->
            outside(disk)
            assertEquals(AppendResult.Check, appender(disk, drafts).append(NOTE, "dos y medio"))
            assertTrue("dos y medio" in drafts.load(NOTE))
        }
        // Ya había uno igual, y hay uno solo: puede ser el de antes.
        unknown(before = "dos\n").let { (disk, drafts) ->
            disk.text = "de fuera\ndos\n"
            assertEquals(Interrupted.State.Changed, appender(disk, drafts).interrupted { true }.single().state)
        }
        // Falta uno de los dos renglones, o está partido.
        for (now in listOf("de fuera\nuno\ndos\n", "de fuera\nuno\ndos\ntr\n")) unknown(added = "dos\ntres").let { (disk, drafts) ->
            disk.text = now
            val app = appender(disk, drafts)
            assertEquals(Interrupted.State.Changed, app.interrupted { true }.single().state)
            assertEquals("dos\ntres", drafts.load(NOTE))
        }
    }

    @Test
    fun `agregar no se lleva lo que dejó otra pantalla`() {
        val disk = Disk().apply { text = "a\n" }
        val drafts = Drafts(disk).apply { texts[NOTE] = "de otra pantalla" }
        assertEquals(AppendResult.Saved, appender(disk, drafts).append(NOTE, "mío"))
        assertEquals("a\nmío\n" to "de otra pantalla", disk.text to drafts.load(NOTE))
        // Si falla, quedan las dos cosas.
        disk.text = null
        assertEquals(AppendResult.Gone, appender(disk, drafts).append(NOTE, "mío"))
        assertEquals("mío\nde otra pantalla", drafts.load(NOTE))
    }

    @Test
    fun `avisa si la nota termina dentro de algo sin cerrar`() {
        for (open in listOf("a\n```\nx", "```kotlin\n", "~~~\n```\n")) assertTrue(NoteAppender.endsInside(open), open)
        for (closed in listOf("", "hola", "```\nx\n```\n", "- a\n- b", "> cita\n", "# T", "| a | b |\n|--|--|\n| 1 | 2 |\n", "$$\nx\n$$\n", "$$\nsin cerrar es texto\n", "---\na: 1\n---\n", "`x")) {
            assertTrue(!NoteAppender.endsInside(closed), closed)
        }
    }

    private companion object {
        const val DONE = "uno\ndos\ntres\ncuatro\n"
    }
}
