package io.github.alexglezfelix.metalmind.core

import io.github.alexglezfelix.metalmind.core.NoteTitle.Problem
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NoteTitleTest {
    private val index = VaultIndex.EMPTY.refresh(
        listOf("Plan.md", "a/Otra.md", "cancio\u0301n.md").map { NoteFile(it, 1, 1, it) },
    ) { "" }

    private fun problem(name: String) = NoteTitle.problem(NoteTitle.clean(name), index)

    @Test
    fun `sin espacios alrededor ni extensión, como en el escritorio`() {
        assertEquals("Plan del lunes", NoteTitle.clean("  Plan del lunes "))
        assertEquals("plan", NoteTitle.clean("plan.md"))
        assertEquals("Plan", NoteTitle.clean("Plan.MD"))
        assertEquals("v1.2", NoteTitle.clean("v1.2"))
        assertEquals("", NoteTitle.clean(" .md"))
    }

    @Test
    fun `qué no vale`() {
        for (good in listOf("Backend senior", "v1.2", "¿Qué", "日本語", "Otra", "a".repeat(240))) if ('?' !in good) assertNull(problem(good), good)
        assertEquals(Problem.Empty, problem("  "))
        assertEquals(Problem.Hidden, problem(".plan"))
        for (c in NoteTitle.FORBIDDEN + "\t\u0000") assertEquals(Problem.Characters, problem("a${c}b"), "${c.code}")
        assertEquals(Problem.TooLong, problem("ñ".repeat(121)))
    }

    @Test
    fun `un nombre tomado, sin distinguir mayúsculas ni cómo estén los acentos`() {
        for (taken in listOf("Plan", "plan", "PLAN.md", "canción")) assertEquals(Problem.Taken, problem(taken), taken)
    }

    @Test
    fun `el archivo se llama como se escribió, y si justo se tomó no se pisa`() {
        val files = linkedMapOf("backend senior.md" to "de otro")
        val folder = object : NoteFolder {
            override fun names() = files.keys.toList()
            override fun create(name: String, content: String) = files.putIfAbsent(name, content) == null
        }
        val now = LocalDateTime.of(2026, 10, 18, 9, 5)
        assertEquals(CaptureResult.Saved("Backend senior-2.md"), Capture.save(folder, "# Otro título", now, "Backend senior"))
        assertEquals("de otro", files["backend senior.md"])
    }

    @Test
    fun `una plantilla sin tocar es solo una propuesta`() {
        val before = Writing("comprar pan")
        val applied = CaptureTemplate(before, Writing("# Plan\ncomprar pan\n", "Plan"))
        assertEquals(before, applied.own(applied.filled))
        val more = Writing("# Plan\ncomprar pan y leche\n", "Plan")
        assertEquals(more, applied.own(more))
    }
}
