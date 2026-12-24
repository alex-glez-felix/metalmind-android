package io.github.alexglezfelix.metalmind.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.text.Normalizer

/** El contenido exacto de una nota cuando se leyó, para saber si es la misma al editarla. */
@JvmInline
value class NoteVersion private constructor(private val sha256: String) {
    companion object {
        fun of(note: ByteArray) = NoteVersion(
            MessageDigest.getInstance("SHA-256").digest(note).joinToString("") { "%02x".format(it) },
        )
    }
}

/** Lo que se puede cambiar de una nota desde el teléfono (docs/edicion.md). */
sealed interface NoteEdit {
    /**
     * Agregar [text] al final, tal cual. No depende de cómo se veía la nota:
     * vale aunque haya cambiado.
     */
    data class Append(val text: String) : NoteEdit

    /**
     * Que el renglón [line] (desde cero, como en [NoteEditor.lines]) diga
     * [new]. Solo vale en la nota que se vio, [seen]: en otra, el mismo número
     * podría ser otro renglón, aunque dijera lo mismo.
     */
    data class ReplaceLine(val seen: NoteVersion, val line: Int, val new: String) : NoteEdit {
        init {
            require('\n' !in new && '\r' !in new) { "un renglón no lleva saltos de línea" }
        }
    }

    /**
     * Cambiar campos de la página de un tag ([TagPageEdit]). Vale aunque la
     * página haya cambiado, si esos campos dicen lo que decían en [seen].
     */
    class PageFields(val seen: TagPage, val changes: List<PageChange>) : NoteEdit

    /**
     * Marcar o desmarcar la casilla de [box]. Solo en la nota que se vio,
     * [seen] (el texto de [VaultIndex]): en otra, el mismo renglón puede ser
     * otra casilla, aunque diga lo mismo.
     */
    class Check(val seen: String, val box: TaskMark) : NoteEdit

    /** Que la nota vuelva a ser [note], si todavía es [seen]. */
    class Restore(val seen: NoteVersion, val note: ByteArray) : NoteEdit
}

/**
 * Lo escrito en el editor, [text], a partir de [base], los bytes que se
 * abrieron. Se junta con la nota como esté ([NoteMerge]). [answers] son las
 * respuestas a los choques, y solo valen en la nota que se vio al darlas.
 * Con [ask], pregunta por cada cambio en vez de juntar.
 */
class Rewrite(val base: ByteArray, val text: String, val answers: Answers? = null, val ask: Boolean = false) : NoteEdit {
    class Answers(val seen: NoteVersion, val choices: List<MergeChoice>)
}

/** Una casilla en el texto de una nota: el renglón y la columna de su marca, y si ahora está marcada. */
data class TaskMark(val line: Int, val column: Int, val checked: Boolean) {
    /** [text] con la marca cambiada, y nada más; `null` si ahí no hay una casilla así. */
    fun toggle(text: String): String? {
        var start = 0
        repeat(line) { start = text.indexOf('\n', start).let { if (it < 0) return null else it + 1 } }
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val at = start + (columnIn(text.substring(start, end)) ?: return null)
        if (at !in 1 until end || text[at - 1] != '[') return null
        val after = at + Character.charCount(text.codePointAt(at))
        if (after >= end || text[after] != ']' || (text[at] != ' ') != checked) return null
        return text.replaceRange(at, after, if (checked) " " else "x")
    }

    /**
     * [column] es del texto que se ve, con cada acento en su letra; en la nota
     * puede ir suelto, y antes de la casilla caber un `%%` que cierra un comentario.
     */
    private fun columnIn(line: String): Int? {
        if (Normalizer.isNormalized(line, Normalizer.Form.NFC)) return column
        var bracket = line.indexOf('[')
        while (bracket >= 0) {
            val seen = TagName.nfc(line.substring(0, bracket + 1)).length
            if (seen >= column) return (bracket + 1).takeIf { seen == column }
            bracket = line.indexOf('[', bracket + 1)
        }
        return null
    }
}

sealed interface EditResult {
    /** La nota entera ya editada. */
    class Edited(val note: ByteArray) : EditResult

    /** La edición no cambia nada. */
    data object Same : EditResult

    /** La nota ya no es la que se vio. */
    data object Changed : EditResult

    /** Los dos lados cambiaron lo mismo de otra manera; [theirs] es la nota que se comparó. */
    class Conflict(val merged: MergedNote, val theirs: ByteArray) : EditResult

    data class NotEditable(val reason: Reason) : EditResult

    enum class Reason {
        /** Más de [NoteEditor.MAX_NOTE_BYTES], antes o después de editarla. */
        TooBig,

        /** No es UTF-8: guardarla cambiaría lo que no se entiende. */
        NotText,

        /** El frontmatter no se puede cambiar sin tocar otra cosa: está roto o escrito de otra forma. */
        Frontmatter,
    }
}

/**
 * Edita una nota sobre los bytes del archivo, sin tocar el disco. Lo que no se
 * edita queda byte por byte: el BOM, los `\r\n`, los acentos en NFD y si había
 * o no salto de línea al final. Por eso trabaja con el archivo y no con el
 * texto de [VaultIndex], que está en NFC.
 */
object NoteEditor {
    /** Lo mismo que lee el índice: más que esto no es una nota. */
    const val MAX_NOTE_BYTES = 4 * 1024 * 1024

    fun apply(note: ByteArray, edit: NoteEdit): EditResult {
        if (note.size > MAX_NOTE_BYTES) return EditResult.NotEditable(EditResult.Reason.TooBig)
        if (decode(note) == null) return EditResult.NotEditable(EditResult.Reason.NotText)
        val edited = when (edit) {
            is NoteEdit.Append -> append(note, edit.text)
            is NoteEdit.ReplaceLine -> {
                if (NoteVersion.of(note) != edit.seen) return EditResult.Changed
                replaceLine(note, edit.line, edit.new)
            }
            is NoteEdit.Check -> {
                val text = String(note, Charsets.UTF_8)
                if (TagName.nfc(text) != edit.seen) return EditResult.Changed
                edit.box.toggle(text)?.toByteArray() ?: return EditResult.Changed
            }
            is NoteEdit.PageFields -> {
                // Con su BOM y sus saltos: se cambia el texto tal cual y vuelve a los mismos bytes.
                val page = String(note, Charsets.UTF_8)
                val now = TagPage.of("", TagName.nfc(page))
                if (edit.changes.any { it.differs(edit.seen, now) }) return EditResult.Changed
                TagPageEdit.apply(page, edit.changes)?.toByteArray() ?: return EditResult.NotEditable(EditResult.Reason.Frontmatter)
            }
            is NoteEdit.Restore -> if (NoteVersion.of(note) == edit.seen) edit.note else return EditResult.Changed
            is Rewrite -> {
                val merged = merge(note, edit) ?: return EditResult.NotEditable(EditResult.Reason.NotText)
                val answers = edit.answers?.takeIf { it.seen == NoteVersion.of(note) && it.choices.size == merged.conflicts.size }
                if (merged.conflicts.isNotEmpty() && answers == null) return EditResult.Conflict(merged, note)
                merged.bytes(answers?.choices.orEmpty())
            }
        }
        return when {
            edited.size > MAX_NOTE_BYTES -> EditResult.NotEditable(EditResult.Reason.TooBig)
            edited.contentEquals(note) -> EditResult.Same
            else -> EditResult.Edited(edited)
        }
    }

    /**
     * Los renglones de la nota, sin el BOM ni sus saltos; `null` si no se puede
     * editar. El salto final cierra el último renglón, no empieza otro.
     */
    fun lines(note: ByteArray): List<String>? {
        if (note.size > MAX_NOTE_BYTES) return null
        if (decode(note) == null) return null
        return lineRanges(note).map { String(note, it.first, it.last + 1 - it.first, Charsets.UTF_8) }
    }

    /** Si el campo que cambia dice otra cosa en [now] que en [seen]. */
    private fun PageChange.differs(seen: TagPage, now: TagPage): Boolean = when (this) {
        is PageChange.Color -> seen.color != now.color
        is PageChange.Icon -> seen.icon != now.icon
        is PageChange.Aliases -> seen.aliases != now.aliases
        is PageChange.Parents -> seen.parents != now.parents
        is PageChange.Template -> seen.template != now.template
    }

    private fun merge(note: ByteArray, edit: Rewrite): MergedNote? {
        val base = NoteLines.of(edit.base) ?: return null
        return NoteMerge.merge(base, edit.text, NoteLines.of(note) ?: return null, edit.ask)
    }

    private fun append(note: ByteArray, text: String): ByteArray {
        // Como en la captura: los saltos del final se juntan en uno.
        val body = text.trimEnd('\n', '\r')
        if (body.isBlank()) return note
        val eol = eol(note)
        val out = ByteArrayOutputStream(note.size + body.length + 4)
        out.write(note)
        if (note.size > bomLength(note) && note.last() != LF) out.write(eol.toByteArray())
        out.write(body.replace("\r\n", "\n").replace("\n", eol).toByteArray())
        out.write(eol.toByteArray())
        return out.toByteArray()
    }

    private fun replaceLine(note: ByteArray, line: Int, new: String): ByteArray {
        val range = lineRanges(note).getOrNull(line)
        requireNotNull(range) { "la nota no tiene renglón $line" }
        return note.copyOfRange(0, range.first) + new.toByteArray() + note.copyOfRange(range.last + 1, note.size)
    }

    /** Los bytes de cada renglón, sin su salto. En UTF-8, un byte `\n` siempre es un salto. */
    private fun lineRanges(note: ByteArray): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var start = bomLength(note)
        while (start < note.size) {
            var end = start
            while (end < note.size && note[end] != LF) end++
            val cr = end < note.size && end > start && note[end - 1] == CR
            ranges += start until if (cr) end - 1 else end
            start = end + 1
        }
        return ranges
    }

    /** El salto de línea que ya usa la nota: el del último renglón que lo tiene. */
    private fun eol(note: ByteArray): String {
        val last = note.indexOfLast { it == LF }
        return if (last > 0 && note[last - 1] == CR) "\r\n" else "\n"
    }

    private fun bomLength(note: ByteArray): Int =
        if (note.size >= BOM.size && BOM.indices.all { note[it] == BOM[it] }) BOM.size else 0

    /** `null` si no es UTF-8 válido, en vez de cambiar lo inválido por `\uFFFD`. */
    private fun decode(note: ByteArray): CharSequence? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(note))
    } catch (_: CharacterCodingException) {
        null
    }

    private const val LF = '\n'.code.toByte()
    private const val CR = '\r'.code.toByte()
    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
}
