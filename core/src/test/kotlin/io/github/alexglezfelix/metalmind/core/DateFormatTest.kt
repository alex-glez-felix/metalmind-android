package io.github.alexglezfelix.metalmind.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/** Los mismos casos que `format.rs` de Metalmind. */
class DateFormatTest {
    private fun at(instant: String, zone: String) = Instant.parse(instant).atZone(ZoneId.of(zone))

    /** Domingo 18 de octubre de 2026, 15:07:09 en la Ciudad de México. */
    private val sunday = at("2026-10-18T21:07:09Z", "-06:00")

    private fun format(format: String, now: ZonedDateTime = sunday) = DateFormat.parse(format)!!.format(now)

    companion object {
        @JvmStatic
        fun codes() = listOf(
            Arguments.of("YYYY-MM-DD", "2026-10-18"),
            Arguments.of("YY/M/D", "26/10/18"),
            Arguments.of("dddd D [de] MMMM", "domingo 18 de octubre"),
            Arguments.of("ddd D MMM", "dom 18 oct"),
            Arguments.of("HH:mm:ss", "15:07:09"),
            Arguments.of("H:m:s", "15:7:9"),
            Arguments.of("hh:mm A", "03:07 PM"),
            Arguments.of("h a", "3 pm"),
            Arguments.of("Z", "-06:00"),
            Arguments.of("ZZ", "-0600"),
            Arguments.of("YYYY/MM/YYYY-MM-DD", "2026/10/2026-10-18"),
            Arguments.of("Do x Q", "18o x Q"),
            Arguments.of("[YYYY] YYYY", "YYYY 2026"),
            Arguments.of("YYYY[]MM", "202610"),
            Arguments.of("D·MMMM ñ", "18·octubre ñ"),
        )
    }

    @ParameterizedTest
    @MethodSource("codes")
    fun `los códigos`(format: String, expected: String) = assertEquals(expected, format(format))

    @Test
    fun `vacío o con un corchete sin cerrar no es un formato`() {
        assertNull(DateFormat.parse(""))
        assertNull(DateFormat.parse("YYYY [de"))
    }

    @Test
    fun `el reloj de doce horas`() {
        assertEquals("12 AM 00", format("h A HH", at("2026-10-18T06:00:00Z", "-06:00")))
        assertEquals("12 PM 12", format("h A HH", at("2026-10-18T18:00:00Z", "-06:00")))
    }

    @Test
    fun `el mismo instante es otro día en otra zona`() {
        val cases = mapOf(
            "Z" to "2026-10-18 03:30 +00:00",
            "-06:00" to "2026-10-17 21:30 -06:00",
            "+05:30" to "2026-10-18 09:00 +05:30",
            "+14:00" to "2026-10-18 17:30 +14:00",
        )
        for ((zone, expected) in cases) {
            assertEquals(expected, format("YYYY-MM-DD HH:mm Z", at("2026-10-18T03:30:00Z", zone)), zone)
        }
    }

    @Test
    fun `la hora que se repite al cambiar el horario difiere en su desfase`() {
        assertEquals("01:30 -04:00", format("HH:mm Z", at("2026-11-01T05:30:00Z", "America/New_York")))
        assertEquals("01:30 -05:00", format("HH:mm Z", at("2026-11-01T06:30:00Z", "America/New_York")))
    }

    @Test
    fun `todos los días y meses, en español aunque el teléfono esté en otro idioma`() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val monday = ZonedDateTime.parse("2026-01-05T09:05:00Z")
            assertEquals(
                "lunes lun, martes mar, miércoles mié, jueves jue, viernes vie, sábado sáb, domingo dom",
                (0L..6).joinToString { format("dddd ddd", monday.plusDays(it)) },
            )
            assertEquals(
                "ene feb mar abr may jun jul ago sep oct nov dic",
                (0L..11).joinToString(" ") { format("MMM", monday.plusMonths(it)) },
            )
            assertEquals("2026-01-05 09:05", format("YYYY-MM-DD HH:mm", monday))
        } finally {
            Locale.setDefault(old)
        }
    }
}
