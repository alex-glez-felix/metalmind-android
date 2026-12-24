package io.github.alexglezfelix.metalmind.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Cuándo cambió una nota, dicho corto: `hace 5 min`, `ayer`, `12 dic`. */
object RelativeDate {
    /**
     * [modified] en milisegundos, visto en [now]. En español como el resto de
     * la app, sea cual sea el idioma del teléfono. Vacío si la carpeta no dice
     * la fecha (0).
     */
    fun of(modified: Long, now: ZonedDateTime): String {
        if (modified <= 0) return ""
        val then = Instant.ofEpochMilli(modified).atZone(now.zone)
        val days = ChronoUnit.DAYS.between(then.toLocalDate(), now.toLocalDate())
        val minutes = Duration.between(then, now).toMinutes()
        return when {
            // Un reloj algo adelantado en otro equipo no es una fecha futura.
            days == 0L && minutes < 1 -> "ahora"
            minutes in 0 until 60 -> "hace $minutes min"
            days == 0L -> "hace ${minutes / 60} h"
            days == 1L -> "ayer"
            days in 2..6 -> "hace $days días"
            then.year == now.year -> "${then.dayOfMonth} ${MONTHS[then.monthValue - 1]}"
            else -> "${then.dayOfMonth} ${MONTHS[then.monthValue - 1]} ${then.year}"
        }
    }

    /** Un momento exacto, para distinguir dos del mismo día: `24 dic 2026, 10:32`. */
    fun moment(at: LocalDateTime): String =
        "${at.dayOfMonth} ${MONTHS[at.monthValue - 1]} ${at.year}, %d:%02d".format(Locale.ROOT, at.hour, at.minute)

    private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
}
