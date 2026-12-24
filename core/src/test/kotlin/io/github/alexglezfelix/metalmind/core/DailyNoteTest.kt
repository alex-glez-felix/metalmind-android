package io.github.alexglezfelix.metalmind.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Los casos de `daily.rs` de metalmind-template. */
class DailyNoteTest {
    private fun at(instant: String, zone: String): ZonedDateTime = Instant.parse(instant).atZone(ZoneId.of(zone))
    private val noon = at("2026-10-18T12:00:00Z", "UTC")

    @Test
    fun `dónde va`() {
        for ((daily, path) in listOf(
            DailyNote() to "diario/2026-10-18",
            DailyNote(folder = "") to "2026-10-18",
            DailyNote(folder = "diario/") to "diario/2026-10-18",
            DailyNote(folder = "notas/diario") to "notas/diario/2026-10-18",
            DailyNote(format = "YYYY/MM/DD") to "diario/2026/10/18",
            DailyNote(folder = "", format = "dddd D [de] MMMM") to "domingo 18 de octubre",
        )) assertEquals(path, daily.path(noon))
    }

    @Test
    fun `el día es el local`() {
        for ((zone, day) in listOf("UTC" to 18, "America/Mexico_City" to 17, "Pacific/Kiritimati" to 18, "Asia/Kolkata" to 18)) {
            assertEquals("diario/2026-10-$day", DailyNote().path(at("2026-10-18T03:30:00Z", zone)), zone)
        }
        assertEquals("diario/2026-10-18", DailyNote().path(at("2026-10-19T05:59:59Z", "America/Mexico_City")))
        assertEquals("diario/2026-10-19", DailyNote().path(at("2026-10-19T06:00:00Z", "America/Mexico_City")))
    }

    @Test
    fun `la plantilla lleva el nombre de la nota`() {
        val now = at("2026-10-18T21:07:00Z", "America/Mexico_City")
        val path = DailyNote(format = "YYYY/MM/YYYY-MM-DD").path(now)!!
        assertEquals("diario/2026/10/2026-10-18", path)
        assertEquals("# 2026-10-18\ndomingo, 15:07\n", NoteTemplate.fill("# {{title}}\n{{date:dddd}}, {{time}}\n", DailyNote.title(path), now).text)
    }

    @Test
    fun `lo que no da una ruta del vault`() {
        for (daily in listOf(
            DailyNote(format = ""),
            DailyNote(format = "YYYY [x"),
            DailyNote(folder = "/diario", format = "YYYY"),
            DailyNote(folder = "/", format = "YYYY"),
            DailyNote(folder = "//", format = "YYYY"),
            DailyNote(folder = "..", format = "YYYY"),
            DailyNote(folder = "", format = "[.]YYYY"),
            DailyNote(folder = "", format = "YYYY//MM"),
            // El escritorio sí podría; el almacenamiento de Android cambia el nombre.
            DailyNote(format = "HH:mm"),
        )) assertNull(daily.path(noon), "$daily")
    }

    @Test
    fun `encuentra la que ya existe`() {
        val paths = listOf("Diario/2026-10-18.md", "2026-10-18.md", "diario/2026-10-18 b.md", "otra/diario/2026-10-19.md")
        val index = VaultIndex.EMPTY.refresh(paths.map { NoteFile("id:$it", 1, 1, it) }) { "" }
        assertEquals("id:2026-10-18.md", DailyNote.find(index, "2026-10-18"))
        assertNull(DailyNote.find(index, "diario/2026-10-19"))
        val exact = VaultIndex.EMPTY.refresh(listOf(NoteFile("a", 1, 1, "diario/2026-10-18.md"))) { "" }
        assertEquals("a", DailyNote.find(exact, "diario/2026-10-18"))
    }
}
