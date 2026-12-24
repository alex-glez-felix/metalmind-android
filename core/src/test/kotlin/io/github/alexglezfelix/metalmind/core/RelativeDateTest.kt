package io.github.alexglezfelix.metalmind.core

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class RelativeDateTest {
    private val now = ZonedDateTime.of(2026, 3, 10, 9, 30, 0, 0, ZoneId.of("America/Mexico_City"))

    private fun of(then: ZonedDateTime) = RelativeDate.of(then.toInstant().toEpochMilli(), now)

    @Test
    fun `de ahora a esta semana`() {
        assertEquals("ahora", of(now.minusSeconds(40)))
        assertEquals("hace 5 min", of(now.minusMinutes(5)))
        assertEquals("hace 9 h", of(now.minusHours(9)))
        assertEquals("ayer", of(now.minusHours(10)))
        assertEquals("ayer", of(now.minusDays(1).withHour(0)))
        assertEquals("hace 2 días", of(now.minusDays(2)))
        assertEquals("hace 6 días", of(now.minusDays(6)))
    }

    @Test
    fun `después, la fecha, con el año si es otro`() {
        assertEquals("3 mar", of(now.minusDays(7)))
        assertEquals("1 ene", of(now.withDayOfYear(1)))
        assertEquals("31 dic 2025", of(now.withDayOfYear(1).minusDays(1)))
    }

    @Test
    fun `recién pasada la medianoche no es ayer`() {
        val midnight = now.withHour(0).withMinute(10)
        assertEquals("hace 20 min", RelativeDate.of(midnight.minusMinutes(20).toInstant().toEpochMilli(), midnight))
    }

    @Test
    fun `un reloj adelantado y una fecha que no se sabe`() {
        assertEquals("ahora", of(now.plusMinutes(3)))
        assertEquals("12 mar", of(now.plusDays(2)))
        assertEquals("", RelativeDate.of(0, now))
    }
}
