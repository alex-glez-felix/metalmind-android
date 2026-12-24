package io.github.alexglezfelix.metalmind.core

import java.time.ZonedDateTime
import java.util.Locale

/**
 * El formato de `{{date:…}}`: los códigos más comunes de moment.js, los mismos
 * que `format.rs` de Metalmind. Una letra que no es código se copia tal cual y
 * lo que va entre corchetes también (`D [de] MMMM`). Los nombres salen en
 * español, sea cual sea el idioma del teléfono.
 */
class DateFormat private constructor(private val pieces: List<(ZonedDateTime) -> String>) {
    fun format(now: ZonedDateTime): String = pieces.joinToString("") { it(now) }

    companion object {
        /** `null` si está vacío o tiene un `[` sin cerrar. */
        fun parse(format: String): DateFormat? {
            if (format.isEmpty()) return null
            val pieces = mutableListOf<(ZonedDateTime) -> String>()
            var at = 0
            while (at < format.length) {
                if (format[at] == '[') {
                    val close = format.indexOf(']', at)
                    if (close < 0) return null
                    val text = format.substring(at + 1, close)
                    pieces += { text }
                    at = close + 1
                    continue
                }
                val code = CODES.firstOrNull { format.startsWith(it.first, at) }
                if (code != null) {
                    pieces += code.second
                    at += code.first.length
                } else {
                    val char = format[at].toString()
                    pieces += { char }
                    at++
                }
            }
            return DateFormat(pieces)
        }

        /** El de `{{date}}`. */
        val DATE = parse("YYYY-MM-DD")!!

        /** El de `{{time}}`. */
        val TIME = parse("HH:mm")!!
    }
}

private fun padded(value: Int, width: Int = 2) = value.toString().padStart(width, '0')

private fun hour12(now: ZonedDateTime) = if (now.hour % 12 == 0) 12 else now.hour % 12

private fun meridiem(now: ZonedDateTime) = if (now.hour < 12) "am" else "pm"

/** Los segundos del desfase (horas locales de antes de 1900) se truncan, como en moment. */
private fun offset(now: ZonedDateTime, separator: String): String {
    val seconds = now.offset.totalSeconds
    val minutes = Math.abs(seconds) / 60
    return (if (seconds < 0) "-" else "+") + padded(minutes / 60) + separator + padded(minutes % 60)
}

private val MONTHS = listOf(
    "enero", "febrero", "marzo", "abril", "mayo", "junio",
    "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre",
)

private val WEEKDAYS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

/** Los más largos primero: `MM` no debe leerse como dos `M`. */
private val CODES: List<Pair<String, (ZonedDateTime) -> String>> = listOf(
    "YYYY" to { padded(it.year, 4) },
    "MMMM" to { MONTHS[it.monthValue - 1] },
    "dddd" to { WEEKDAYS[it.dayOfWeek.value - 1] },
    "MMM" to { MONTHS[it.monthValue - 1].take(3) },
    "ddd" to { WEEKDAYS[it.dayOfWeek.value - 1].take(3) },
    "YY" to { padded(Math.floorMod(it.year, 100)) },
    "MM" to { padded(it.monthValue) },
    "DD" to { padded(it.dayOfMonth) },
    "HH" to { padded(it.hour) },
    "hh" to { padded(hour12(it)) },
    "mm" to { padded(it.minute) },
    "ss" to { padded(it.second) },
    "ZZ" to { offset(it, "") },
    "M" to { it.monthValue.toString() },
    "D" to { it.dayOfMonth.toString() },
    "H" to { it.hour.toString() },
    "h" to { hour12(it).toString() },
    "m" to { it.minute.toString() },
    "s" to { it.second.toString() },
    "A" to { meridiem(it).uppercase(Locale.ROOT) },
    "a" to { meridiem(it) },
    "Z" to { offset(it, ":") },
)
