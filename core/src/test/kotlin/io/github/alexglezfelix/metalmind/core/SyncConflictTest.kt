package io.github.alexglezfelix.metalmind.core

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncConflictTest {
    private val at = LocalDateTime.of(2026, 12, 24, 10, 32, 5)

    private fun original(path: String) = SyncConflict.of(path)?.original

    @Test
    fun `dice de qué nota es copia y cuándo se apartó`() {
        assertEquals(SyncConflict("nota.md", at), SyncConflict.of("nota.sync-conflict-20261224-103205-ABCDEF7.md"))
        // Sin el equipo al final también.
        assertEquals(SyncConflict("nota.md", at), SyncConflict.of("nota.sync-conflict-20261224-103205.md"))
    }

    @Test
    fun `con puntos, espacios y acentos en el nombre`() {
        assertEquals("v1.2.md", original("v1.2.sync-conflict-20261224-103205-ABCDEF7.md"))
        assertEquals("Reunión del lunes.md", original("Reunión del lunes.sync-conflict-20261224-103205-ABCDEF7.md"))
        assertEquals("nota.MD", original("nota.sync-conflict-20261224-103205-ABCDEF7.MD"))
    }

    @Test
    fun `en una subcarpeta, la original es la de al lado`() {
        assertEquals("a/b.c/nota.md", original("a/b.c/nota.sync-conflict-20261224-103205-ABCDEF7.md"))
        assertNull(original("a.sync-conflict-20261224-103205-ABCDEF7.md/nota.md"))
    }

    @Test
    fun `lo que solo se parece es una nota normal`() {
        for (path in listOf(
            "nota.md",
            "sobre los sync-conflict.md",
            "nota.sync-conflict-.md",
            "nota.sync-conflict-20261224.md",
            "nota.sync-conflict-20261324-103205-ABCDEF7.md",
            "nota.sync-conflict-20260230-103205-ABCDEF7.md",
            "nota.sync-conflict-20261224-103205-ABCDEF7 (revisada).md",
            ".sync-conflict-20261224-103205-ABCDEF7.md",
        )) assertNull(SyncConflict.of(path), path)
    }

    @Test
    fun `la fecha de la copia, con la hora`() {
        assertEquals("24 dic 2026, 10:32", RelativeDate.moment(at))
        assertEquals("1 ene 2027, 0:05", RelativeDate.moment(LocalDateTime.of(2027, 1, 1, 0, 5)))
    }

    private fun index(vararg paths: String) =
        VaultIndex.EMPTY.refresh(paths.map { NoteFile("id:$it", 1, 1, it) }) { "" }

    @Test
    fun `la original lleva a sus copias, la más reciente primero`() {
        val old = "p/nota.sync-conflict-20261201-080000-ABCDEF7.md"
        val new = "p/nota.sync-conflict-20261224-103205-ZZZZZZ2.md"
        val vault = index("p/nota.md", old, new, "nota.md", "p/nota.sync.md", "p/q/nota.sync-conflict-20261224-103205-ABCDEF7.md")
        val info = vault.conflictInfo("p/nota.md") as ConflictInfo.Copies
        assertEquals(listOf("id:$new", "id:$old"), info.copies.map { it.first })
        assertNull(vault.conflictInfo("nota.md"))
        assertNull(vault.conflictInfo("p/nota.sync.md"))
    }

    @Test
    fun `la copia lleva a la original, si sigue ahí`() {
        val copy = "nota.sync-conflict-20261224-103205-ABCDEF7.md"
        assertEquals(ConflictInfo.Copy(SyncConflict("nota.md", at), "id:nota.md"), index("nota.md", copy).conflictInfo(copy))
        assertEquals(ConflictInfo.Copy(SyncConflict("nota.md", at), null), index("otra.md", copy).conflictInfo(copy))
    }
}
