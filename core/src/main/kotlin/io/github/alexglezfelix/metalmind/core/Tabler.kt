package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** Un ícono de 24 × 24 hecho de trazos o rellenos de un solo color. */
data class TablerIcon(val paths: List<Shape>) {
    /** Un `<path>`: [data] es su `d`. */
    data class Shape(val data: String, val fill: Boolean, val stroke: Boolean, val alpha: Float)
}

/**
 * El set de íconos de Tabler, el mismo archivo que trae el escritorio
 * (`scripts/tabler.sh`): 6257 íconos en 340 KB. Descomprimido ocupa 2.2 MB y
 * queda así, en bytes: solo se arman los íconos que se piden.
 */
class Tabler private constructor(private val bytes: ByteArray) {
    /** Dónde empieza cada línea: `nombre<tab>contenido`, en orden de nombre. */
    private val lines: IntArray = run {
        val starts = ArrayList<Int>()
        var at = 0
        while (at < bytes.size) {
            starts += at
            while (at < bytes.size && bytes[at] != NEWLINE) at++
            at++
        }
        starts.toIntArray()
    }

    val size: Int get() = lines.size

    val names: List<String> get() = lines.map { line(it).substringBefore('\t') }

    /** `null` si el set no lo tiene. */
    operator fun get(name: String): TablerIcon? {
        var low = 0
        var high = lines.lastIndex
        while (low <= high) {
            val middle = (low + high) / 2
            val line = line(lines[middle])
            val found = line.substringBefore('\t')
            // Los nombres son ASCII: el orden de las letras es el de los bytes.
            when {
                found < name -> low = middle + 1
                found > name -> high = middle - 1
                else -> return parse(line.substringAfter('\t'))
            }
        }
        return null
    }

    private fun line(start: Int): String {
        var end = start
        while (end < bytes.size && bytes[end] != NEWLINE) end++
        return String(bytes, start, end - start, Charsets.UTF_8)
    }

    private fun parse(content: String): TablerIcon {
        // Todo va en un `<g>` con el trazo o el relleno, y algún `<path>` dice otra cosa.
        val group = attributes(content.substringBefore("><"))
        return TablerIcon(
            PATH.findAll(content).map { match ->
                val own = attributes(match.value)
                fun paints(what: String) = (own[what] ?: group[what] ?: "none") != "none"
                TablerIcon.Shape(own.getValue("d"), paints("fill"), paints("stroke"), own["opacity"]?.toFloat() ?: 1f)
            }.toList(),
        )
    }

    private fun attributes(tag: String): Map<String, String> = ATTRIBUTE.findAll(tag).associate { it.groupValues[1] to it.groupValues[2] }

    companion object {
        private const val NEWLINE = '\n'.code.toByte()
        private val PATH = Regex("<path [^>]*>")
        private val ATTRIBUTE = Regex("([a-z-]+)=\"([^\"]*)\"")

        /** El que viene con la app. */
        fun load(): Tabler = decode(Tabler::class.java.getResourceAsStream("/tabler.deflate") ?: throw IOException("falta tabler.deflate"))

        internal fun decode(input: InputStream): Tabler = Tabler(InflaterInputStream(input, Inflater(true)).use { it.readBytes() })
    }
}
