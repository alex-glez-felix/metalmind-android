package io.github.alexglezfelix.metalmind.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Un renglón y el salto que lo cierra: `\n`, `\r\n` o nada, si es el último. */
data class NoteLine(val text: String, val end: String)

/**
 * Los bytes de una nota como renglones, sin perder nada: el BOM, el salto de
 * cada uno y los acentos como estén. El último nunca tiene salto; si la nota
 * termina en uno, es un renglón vacío.
 */
class NoteLines(val bom: Boolean, val lines: List<NoteLine>) {
    /** Lo que se ve y se edita: sin el BOM y con `\n`. */
    val text: String by lazy { lines.joinToString("\n") { it.text } }

    fun bytes(): ByteArray {
        val out = ByteArrayOutputStream()
        if (bom) out.write(BOM)
        for (line in lines) {
            out.write(line.text.toByteArray())
            out.write(line.end.toByteArray())
        }
        return out.toByteArray()
    }

    companion object {
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /** `null` si no se puede editar: no es UTF-8, es enorme, o no se puede volver a escribir igual. */
        fun of(note: ByteArray): NoteLines? {
            if (note.size > NoteEditor.MAX_NOTE_BYTES) return null
            val bom = note.size >= BOM.size && BOM.indices.all { note[it] == BOM[it] }
            val from = if (bom) BOM.size else 0
            val text = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(note, from, note.size - from)).toString()
            } catch (_: CharacterCodingException) {
                return null
            }
            return NoteLines(bom, split(text)).takeIf { it.bytes().contentEquals(note) }
        }

        /** Lo que se está escribiendo, tal cual: a medio emoji no hay bytes que lo digan. */
        fun typed(text: String) = NoteLines(false, split(text))

        private fun split(text: String): List<NoteLine> = buildList {
            var start = 0
            while (true) {
                val end = text.indexOf('\n', start)
                if (end < 0) {
                    add(NoteLine(text.substring(start), ""))
                    return@buildList
                }
                val cr = end > start && text[end - 1] == '\r'
                add(if (cr) NoteLine(text.substring(start, end - 1), "\r\n") else NoteLine(text.substring(start, end), "\n"))
                start = end + 1
            }
        }
    }
}
