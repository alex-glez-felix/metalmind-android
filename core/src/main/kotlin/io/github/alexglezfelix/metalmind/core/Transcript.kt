package io.github.alexglezfelix.metalmind.core

/** Lo que devuelve whisper, listo para el campo de captura. */
object Transcript {
    /** `[Música]`, `(risas)`, `[BLANK_AUDIO]`, `♪`: no es habla. */
    private val NOT_SPEECH = Regex("""^[\[(（*♪].*[\])）*♪]$|^[♪\s]+$""")

    /**
     * Frases que whisper inventa con ruido o silencio, aprendidas de subtítulos
     * de YouTube. Solo las que nadie dictaría en una nota.
     */
    private val HALLUCINATIONS = listOf(
        "amara.org",
        "subtítulos realizados por",
        "subtitulado por",
    )

    /**
     * Junta los segmentos (uno por línea) en un párrafo, sin los que no son
     * habla. Vacío si no queda nada.
     */
    fun clean(raw: String): String = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !NOT_SPEECH.matches(it) }
        .filter { segment -> HALLUCINATIONS.none { segment.lowercase().contains(it) } }
        .joinToString(" ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** Lo que se escribe, y dónde queda el cursor dentro de eso. */
    data class Inserted(val text: String, val cursor: Int)

    /**
     * [transcript] para ponerlo entre [before] y [after], los caracteres de los
     * lados (`null`, ninguno): con un espacio donde haga falta para no pegarlo a
     * una palabra.
     */
    fun between(before: Char?, after: Char?, transcript: String): Inserted {
        val lead = if (before != null && !before.isWhitespace()) " " else ""
        val trail = if (after != null && !after.isWhitespace()) " " else ""
        return Inserted(lead + transcript + trail, lead.length + transcript.length)
    }
}
