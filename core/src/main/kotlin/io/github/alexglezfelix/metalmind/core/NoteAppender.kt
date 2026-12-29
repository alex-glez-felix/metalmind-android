package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/**
 * Lo escrito para agregar a cada nota y todavía sin guardar; vacío si no hay
 * nada. Lo comparten todas las pantallas: se cambia con [change], que no pisa
 * lo que no se leyó.
 */
interface AppendDrafts {
    fun load(note: String): String
    fun save(note: String, text: String)
}

/**
 * Pone [text] en el borrador de quien leyó [seen]. Si entretanto dice otra
 * cosa (lo escribió otra pantalla, o ya se agregó a la nota), no la pisa: le
 * suma solo lo que se escribió desde [seen]. Devuelve lo que quedó.
 */
fun AppendDrafts.change(note: String, seen: String, text: String): String = synchronized(this) {
    val now = load(note)
    val kept = when {
        now == seen || now == text -> text
        text == seen -> now
        else -> {
            val added = (if (text.startsWith(seen)) text.substring(seen.length) else text).trimStart('\n')
            when {
                now.isBlank() -> added
                added.isBlank() || now.hasLines(added) -> now
                else -> now.trimEnd('\n') + "\n" + added
            }
        }
    }
    if (kept != now) save(note, kept)
    kept
}

/** Si [text] está entero, en renglones suyos: `sí` no está en `así`. */
private fun String.hasLines(text: String) = "\n${text.trim('\n')}\n" in "\n$this\n"

/** Lo que dice [text] ya está en la nota: si es lo que tiene el borrador, se vacía. Lo que se haya escrito después sigue. */
internal fun AppendDrafts.added(note: String, text: String) = synchronized(this) {
    val now = load(note)
    when {
        now == text -> save(note, "")
        text.isNotBlank() && now.startsWith(text) -> save(note, now.substring(text.length).trimStart('\n'))
    }
}

sealed interface AppendResult {
    /** Está al final de la nota, comprobado. */
    data object Saved : AppendResult

    /** No se agregó; la nota sigue como estaba. */
    data class NotSaved(val cause: String?) : AppendResult

    /** Otro programa cambió la nota mientras se guardaba: puede estar o no. Que se mire antes de repetir. */
    data object Check : AppendResult

    /** La nota ya no está. */
    data object Gone : AppendResult

    data class NotEditable(val reason: EditResult.Reason) : AppendResult
}

/** Algo que se iba a agregar cuando la app se cerró, y no quedó en la nota. */
data class Interrupted(val note: String, val text: String, val state: State) {
    enum class State { NotApplied, Changed, Gone }
}

/**
 * Agrega texto al final de las notas con [NoteWriter]. Lo escrito está siempre
 * en [drafts] hasta que se comprueba que quedó en la nota: ningún fallo lo
 * pierde, y ninguno lo agrega dos veces.
 *
 * Usa el disco: fuera del hilo principal. Uno por proceso.
 */
class NoteAppender(private val writer: NoteWriter, private val drafts: AppendDrafts) {
    init {
        writer.own { edit -> if (edit.kind == PendingEdit.Kind.Append) drafts.added(edit.note, edit.text) }
    }

    @Synchronized
    fun append(note: String, text: String): AppendResult {
        // Lo que haya de otra pantalla no se toca; si esto falla, se juntan.
        synchronized(drafts) { if (drafts.load(note).let { it.isBlank() || it == text }) drafts.save(note, text) }
        try {
            // Lo de una vez anterior que falló: pudo haber quedado en la nota.
            pending(note)?.let { before ->
                // Ya se dijo que no se agregó, y se siguió escribiendo: la nota vuelve a como estaba y va todo de una vez.
                if (before.text != text && text.startsWith(before.text) && writer.discard(before)) return@let
                when (recover(before)) {
                    Recovery.Saved -> {
                        if (before.text == text) return AppendResult.Saved
                        // Aquello ya está: va solo lo que se escribió después.
                        if (text.startsWith(before.text + "\n")) return append(note, text.substring(before.text.length).trimStart('\n'))
                    }
                    Recovery.NotApplied -> release(before)
                    Recovery.Changed -> {
                        release(before)
                        return AppendResult.Check
                    }
                    Recovery.Gone -> {
                        release(before)
                        return AppendResult.Gone
                    }
                }
            }
            return when (val result = writer.save(note, NoteEdit.Append(text)) { drafts.added(note, text) }) {
                // Sin nada que agregar (solo espacios), tampoco hay nada que guardar.
                SaveResult.Saved, SaveResult.Same -> AppendResult.Saved
                SaveResult.Changed -> AppendResult.NotSaved(null).also { keep(note, text) }
                SaveResult.Gone -> AppendResult.Gone.also { keep(note, text) }
                is SaveResult.NotEditable -> AppendResult.NotEditable(result.reason).also { keep(note, text) }
                // Queda algo del editor sin resolver en esta nota.
                is SaveResult.Unresolved, is SaveResult.Conflict -> AppendResult.Check.also { keep(note, text) }
                is SaveResult.Unfinished -> finish(result.edit, result.cause)
            }
        } catch (e: IOException) {
            // Si quedó anotado, se resuelve la próxima vez.
            keep(note, text)
            return AppendResult.NotSaved(e.message)
        }
    }

    /** Si hay algo escrito para [note] que falta agregarle. */
    internal fun hasUnsaved(note: String): Boolean = drafts.load(note).isNotBlank() || pending(note) != null

    /** Lo que se iba a agregar a [from], a [to]. */
    internal fun move(from: String, to: String) = synchronized(drafts) {
        val text = drafts.load(from)
        if (text.isBlank()) return
        drafts.change(to, "", text)
        drafts.save(from, "")
    }

    /** Lo que falló a la mitad, con la app viva. */
    private fun finish(edit: PendingEdit, cause: IOException?): AppendResult = when (recover(edit)) {
        Recovery.Saved -> AppendResult.Saved
        Recovery.NotApplied -> {
            release(edit)
            AppendResult.NotSaved(cause?.message)
        }
        Recovery.Changed -> {
            release(edit)
            AppendResult.Check
        }
        Recovery.Gone -> {
            release(edit)
            AppendResult.Gone
        }
    }

    /**
     * Al abrir la app: completa lo que quedó a medias y devuelve lo que no
     * quedó en su nota. Sigue anotado hasta [release] o [forget]. Solo las
     * notas de [inVault]: a las de otra carpeta no hay acceso.
     */
    @Synchronized
    fun interrupted(inVault: (String) -> Boolean): List<Interrupted> = writer.unresolved().filter { it.kind == PendingEdit.Kind.Append && inVault(it.note) }.mapNotNull { edit ->
        val state = try {
            when (recover(edit)) {
                Recovery.Saved -> return@mapNotNull null
                Recovery.NotApplied -> Interrupted.State.NotApplied
                Recovery.Changed -> Interrupted.State.Changed
                Recovery.Gone -> Interrupted.State.Gone
            }
        } catch (_: IOException) {
            return@mapNotNull null
        }
        Interrupted(edit.note, edit.text, state)
    }

    /** Lo deja como borrador de su nota, para verlo y decidir ahí. */
    @Synchronized
    fun release(interrupted: Interrupted) {
        pending(interrupted.note)?.let(::release)
    }

    /** Deja [text] de borrador en [note], sin perder lo que ya hubiera. */
    @Synchronized
    fun keep(note: String, text: String) = synchronized(drafts) {
        val draft = drafts.load(note)
        when {
            draft.isBlank() -> drafts.save(note, text)
            !draft.hasLines(text) -> drafts.save(note, text.trimEnd('\n') + "\n" + draft)
        }
    }

    /** Lo olvida, también como borrador. */
    @Synchronized
    fun forget(interrupted: Interrupted) {
        // Primero la nota: si no se puede devolver a como estaba, no se olvida nada.
        pending(interrupted.note)?.let { if (!writer.discard(it)) writer.forget(it) }
        drafts.added(interrupted.note, interrupted.text)
    }

    /** Antes de que el editor escriba en [note]: lo que se estaba agregando queda en ella o de borrador. */
    @Synchronized
    fun settle(note: String) {
        val edit = pending(note) ?: return
        if (recover(edit) != Recovery.Saved) release(edit)
    }

    private fun pending(note: String) = writer.unresolved().firstOrNull { it.note == note && it.kind == PendingEdit.Kind.Append }

    private fun recover(edit: PendingEdit): Recovery {
        val result = writer.recover(edit) { drafts.added(edit.note, edit.text) }
        if (result != Recovery.Changed || !arrived(edit)) return result
        drafts.added(edit.note, edit.text)
        writer.landed(edit)
        return Recovery.Saved
    }

    /**
     * Si lo agregado está en la nota, que después cambió otro equipo: cada
     * renglón, al menos las veces que estaba al terminar de escribirla. Otro
     * igual que llegara justo entonces cuenta como este: el texto está.
     */
    private fun arrived(edit: PendingEdit): Boolean {
        // Se siguió en el mismo renglón: lo nuevo no se puede separar de lo que ya está.
        val draft = drafts.load(edit.note)
        if (draft.startsWith(edit.text) && draft.getOrNull(edit.text.length).let { it != null && it != '\n' } && !edit.text.endsWith('\n')) return false
        val now = counts(writer.read(edit.note) ?: return false) ?: return false
        val before = counts(edit.before) ?: return false
        val added = counts(edit.after)?.filter { (line, n) -> n > (before[line] ?: 0) } ?: return false
        return added.isNotEmpty() && added.all { (line, n) -> (now[line] ?: 0) >= n }
    }

    private fun counts(note: ByteArray): Map<String, Int>? =
        NoteLines.of(note)?.lines?.map { it.text }?.filter { it.isNotBlank() }?.groupingBy { it }?.eachCount()

    private fun release(edit: PendingEdit) {
        keep(edit.note, edit.text)
        // Ya se vio cómo quedó la nota, y no es a medias.
        writer.forget(edit)
    }

    companion object {
        /**
         * Si la nota termina dentro de algo sin cerrar (un bloque de código, un
         * comentario): lo que se agregue quedará ahí y no como texto.
         */
        fun endsInside(note: String): Boolean {
            if (note.isBlank()) return false
            val blocks = NoteMarkdown.parse(note.trimEnd('\n', '\r') + "\n" + MARK).blocks
            return blocks.none { it !is Block.Code && it !is Block.Math && MARK in it.toString() }
        }

        /** Una palabra que ninguna nota tiene. */
        private const val MARK = "qzxmarcaxzq"
    }
}
