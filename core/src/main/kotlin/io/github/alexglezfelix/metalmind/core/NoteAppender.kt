package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/** Lo escrito para agregar a cada nota y todavía sin guardar; vacío si no hay nada. */
interface AppendDrafts {
    fun load(note: String): String
    fun save(note: String, text: String)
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
    @Synchronized
    fun append(note: String, text: String): AppendResult {
        drafts.save(note, text)
        try {
            // Lo de una vez anterior que falló: pudo haber quedado en la nota.
            pending(note)?.let { before ->
                when (recover(before)) {
                    Recovery.Saved -> if (before.text == text) return AppendResult.Saved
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
            return when (val result = writer.save(note, NoteEdit.Append(text)) { drafts.save(note, "") }) {
                // Sin nada que agregar (solo espacios), tampoco hay nada que guardar.
                SaveResult.Saved, SaveResult.Same -> AppendResult.Saved
                SaveResult.Changed -> AppendResult.NotSaved(null)
                SaveResult.Gone -> AppendResult.Gone
                is SaveResult.NotEditable -> AppendResult.NotEditable(result.reason)
                // Queda algo del editor sin resolver en esta nota.
                is SaveResult.Unresolved, is SaveResult.Conflict -> AppendResult.Check
                is SaveResult.Unfinished -> finish(result.edit, result.cause)
            }
        } catch (e: IOException) {
            // Si quedó anotado, se resuelve la próxima vez.
            return AppendResult.NotSaved(e.message)
        }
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
    fun keep(note: String, text: String) {
        val draft = drafts.load(note)
        when {
            draft.isBlank() -> drafts.save(note, text)
            text !in draft -> drafts.save(note, text.trimEnd('\n') + "\n" + draft)
        }
    }

    /** Lo olvida, también como borrador. */
    @Synchronized
    fun forget(interrupted: Interrupted) {
        if (drafts.load(interrupted.note) == interrupted.text) drafts.save(interrupted.note, "")
        pending(interrupted.note)?.let(writer::discard)
    }

    /** Antes de que el editor escriba en [note]: lo que se estaba agregando queda en ella o de borrador. */
    @Synchronized
    fun settle(note: String) {
        val edit = pending(note) ?: return
        if (recover(edit) != Recovery.Saved) release(edit)
    }

    private fun pending(note: String) = writer.unresolved().firstOrNull { it.note == note && it.kind == PendingEdit.Kind.Append }

    private fun recover(edit: PendingEdit): Recovery = writer.recover(edit) {
        if (drafts.load(edit.note) == edit.text) drafts.save(edit.note, "")
    }

    private fun release(edit: PendingEdit) {
        keep(edit.note, edit.text)
        writer.discard(edit)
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
