package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/** Una mezcla que se guardó sin preguntar, con lo que hace falta para deshacerla. */
class Joined(val draft: NoteDraft, val before: ByteArray, val after: ByteArray)

sealed interface EditorResult {
    /**
     * La nota quedó como [note]. Si traía algo de otro equipo, [joined] dice
     * con qué se juntó.
     */
    class Saved(val note: ByteArray, val joined: Joined?) : EditorResult

    /** Se tocó lo mismo en los dos lados. El archivo sigue como llegó y lo escrito, en borrador. */
    class Conflict(val merged: MergedNote, val theirs: ByteArray) : EditorResult

    /** La nota ya no está; lo escrito sigue en borrador. */
    data object Gone : EditorResult

    data class NotEditable(val reason: EditResult.Reason) : EditorResult

    /** No se pudo escribir; lo escrito sigue en borrador. */
    data class NotSaved(val cause: String?) : EditorResult
}

/**
 * Guarda lo que se escribe en el editor (docs/edicion.md §8) con [NoteWriter].
 * Está en [drafts] hasta comprobar que quedó en la nota.
 *
 * Usa el disco: fuera del hilo principal. Uno por proceso.
 */
class NoteEditing(private val writer: NoteWriter, private val drafts: NoteDrafts, private val appender: NoteAppender) {
    /** La nota para editarla: su borrador si lo hay, o como está. `null` si ya no está. */
    @Synchronized
    fun open(note: String): Opened? {
        resolve(note)
        drafts.load(note)?.let { return Opened.Draft(it, unsaved = true) }
        val bytes = writer.read(note) ?: return null
        if (bytes.size > NoteEditor.MAX_NOTE_BYTES) return Opened.NotEditable(EditResult.Reason.TooBig)
        val lines = NoteLines.of(bytes) ?: return Opened.NotEditable(EditResult.Reason.NotText)
        return Opened.Draft(NoteDraft(note, bytes, lines.text, 0), unsaved = false)
    }

    sealed interface Opened {
        /** [unsaved], si había algo escrito de antes. */
        class Draft(val draft: NoteDraft, val unsaved: Boolean) : Opened
        class NotEditable(val reason: EditResult.Reason) : Opened
    }

    @Synchronized
    fun keep(draft: NoteDraft) = drafts.save(draft)

    @Synchronized
    fun draft(note: String): NoteDraft? = drafts.load(note)

    /** Olvida lo escrito; la nota queda como esté. */
    @Synchronized
    fun discard(note: String) {
        pending(note)?.let(writer::discard)
        drafts.remove(note)
    }

    /** Guarda [draft]; con [answers], lo que se eligió en cada choque. */
    @Synchronized
    fun save(draft: NoteDraft, answers: Rewrite.Answers? = null): EditorResult {
        var latest = draft
        try {
            // Lo de una vez anterior pudo quedar en la nota: entonces se parte de ahí.
            resolve(draft.note)?.let { saved -> if (saved.base.contentEquals(draft.base)) latest = draft.after(saved.text) }
            drafts.save(latest)
            // Si la reemplazan justo al escribir, se junta otra vez con lo que llegó.
            repeat(ATTEMPTS - 1) { attempt(latest, answers)?.let { return it } }
            return attempt(latest, answers) ?: EditorResult.NotSaved(null)
        } catch (e: IOException) {
            return EditorResult.NotSaved(e.message)
        }
    }

    /** `null` si otro programa cambió la nota a la mitad: vale intentar de nuevo. */
    private fun attempt(draft: NoteDraft, answers: Rewrite.Answers?): EditorResult? {
        var saved: EditorResult.Saved? = null
        fun saved(edit: PendingEdit) {
            val mixed = !edit.before.contentEquals(draft.base)
            saved = EditorResult.Saved(edit.after, if (mixed) Joined(draft, edit.before, edit.after) else null)
            drafts.remove(draft.note)
        }
        return when (val result = writer.save(draft.note, Rewrite(draft.base, draft.text, answers, draft.ask), ::saved)) {
            SaveResult.Saved -> saved
            SaveResult.Same -> {
                drafts.remove(draft.note)
                writer.read(draft.note)?.let { EditorResult.Saved(it, null) } ?: EditorResult.Gone
            }
            is SaveResult.Conflict -> EditorResult.Conflict(result.merged, result.theirs)
            SaveResult.Gone -> EditorResult.Gone
            is SaveResult.NotEditable -> EditorResult.NotEditable(result.reason)
            SaveResult.Changed, is SaveResult.Unresolved -> EditorResult.NotSaved(null)
            is SaveResult.Unfinished -> when (writer.recover(result.edit) { saved(result.edit) }) {
                Recovery.Saved -> saved
                // Lo escrito está en el borrador: no hace falta la anotación.
                Recovery.Changed -> null.also { writer.discard(result.edit) }
                Recovery.Gone -> EditorResult.Gone.also { writer.discard(result.edit) }
                Recovery.NotApplied -> EditorResult.NotSaved(result.cause?.message).also { writer.discard(result.edit) }
            }
        }
    }

    /**
     * Deshace una mezcla: la nota vuelve a como llegó y lo escrito, a borrador,
     * que ahora preguntará. `false` si la nota ya es otra: entonces no se toca.
     */
    @Synchronized
    fun undo(joined: Joined): Boolean {
        val note = joined.draft.note
        val draft = joined.draft.run { NoteDraft(this.note, base, text, cursor, ask = true) }
        // Primero el borrador: si algo falla después, lo escrito está en los dos sitios.
        drafts.save(draft)
        val result = try {
            writer.save(note, NoteEdit.Restore(NoteVersion.of(joined.after), joined.before))
        } catch (_: IOException) {
            SaveResult.Changed
        }
        return when (result) {
            SaveResult.Saved -> true
            // Se empezó a escribir: lo escrito se queda en borrador pase lo que pase.
            is SaveResult.Unfinished -> try {
                (writer.recover(result.edit) == Recovery.Saved).also { if (!it) writer.discard(result.edit) }
            } catch (_: IOException) {
                false
            }
            // No se tocó: la mezcla sigue en la nota.
            else -> false.also { drafts.remove(note) }
        }
    }

    /**
     * Hace en [note] un cambio chico, que no lleva texto que cuidar: los campos
     * de una página o una casilla. Lo que se estuviera editando en ella sigue en
     * su borrador, que al guardarse se junta con esto.
     *
     * @throws IOException si no se pudo escribir.
     */
    @Synchronized
    fun change(note: String, edit: NoteEdit): SaveResult {
        resolve(note)
        val result = writer.save(note, edit)
        if (result !is SaveResult.Unfinished) return result
        val recovered = writer.recover(result.edit)
        if (recovered == Recovery.Saved) return SaveResult.Saved
        writer.discard(result.edit)
        return if (recovered == Recovery.NotApplied) throw result.cause ?: IOException("no se pudo escribir") else SaveResult.Changed
    }

    /** Al abrir la app: completa los guardados a medias. Lo que no quedó sigue en su borrador. */
    @Synchronized
    fun recover(inVault: (String) -> Boolean) {
        for (edit in writer.unresolved()) {
            if (edit.kind == PendingEdit.Kind.Append || !inVault(edit.note)) continue
            try {
                resolve(edit.note)
            } catch (_: IOException) {
                // Sigue anotado.
            }
        }
    }

    /**
     * Cómo quedó lo que se estaba escribiendo en [note] cuando la app se cerró.
     * Si está en la nota, lo que diga su borrador de más se escribió después: el
     * borrador pasa a partir de lo guardado. Devuelve lo que sí quedó.
     */
    private fun resolve(note: String): NoteDraft? {
        appender.settle(note)
        val edit = pending(note) ?: return null
        if (edit.kind != PendingEdit.Kind.Rewrite) {
            // Al deshacer una mezcla, el borrador ya tiene lo escrito, haya
            // vuelto la nota o no. Una página o una casilla, o quedó o se toca otra vez.
            if (writer.recover(edit) != Recovery.Saved) writer.discard(edit)
            return null
        }
        val draft = drafts.load(note)
        val saved = writer.recover(edit) {
            when {
                draft == null -> {}
                draft.text == edit.text -> drafts.remove(note)
                else -> drafts.save(draft.after(edit.text))
            }
        } == Recovery.Saved
        // Lo escrito está en el borrador, que se junta con lo que haya.
        if (!saved) writer.discard(edit)
        return if (saved) NoteDraft(note, draft?.base ?: edit.before, edit.text, 0) else null
    }

    private fun pending(note: String) = writer.unresolved().firstOrNull { it.note == note && it.kind != PendingEdit.Kind.Append }


    private companion object {
        const val ATTEMPTS = 3
    }
}
