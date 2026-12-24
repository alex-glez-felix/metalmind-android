package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import kotlin.random.Random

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

    /** No se pudo escribir. Con [kept], lo escrito está en borrador; si no, solo en la pantalla. */
    data class NotSaved(val cause: String?, val kept: Boolean = true) : EditorResult
}

/**
 * Guarda lo que se escribe en el editor (docs/edicion.md §8) con [NoteWriter].
 * Está en [drafts] hasta comprobar que quedó en la nota.
 *
 * Es el único dueño de los borradores. Hay uno por nota y puede haber varias
 * pantallas con ella, así que cada uno lleva una versión: lo que llega de quien
 * no leyó la última no la pisa, se le suma ([put]).
 *
 * Usa el disco: fuera del hilo principal. Uno por proceso.
 */
class NoteEditing(private val writer: NoteWriter, private val drafts: NoteDrafts, private val appender: NoteAppender) {
    /** La versión del borrador que hay de cada nota, para no leerlo cada vez. */
    private val versions = HashMap<String, Long>()

    init {
        writer.own { edit -> if (edit.kind == PendingEdit.Kind.Rewrite) landed(edit) }
    }

    /** La nota para editarla: su borrador si lo hay, o como está. `null` si ya no está. */
    @Synchronized
    fun open(note: String): Opened? {
        resolve(note)
        load(note)?.let { return Opened.Draft(it, unsaved = true) }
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

    /** El borrador de [note], si tiene. */
    @Synchronized
    fun draft(note: String): NoteDraft? = load(note)

    /**
     * Deja [draft] de borrador y devuelve cómo quedó: con su versión nueva y,
     * si otra pantalla había escrito, también con lo suyo.
     *
     * @throws IOException si no cupo.
     */
    @Synchronized
    fun keep(draft: NoteDraft): NoteDraft = put(draft)

    /**
     * Olvida lo escrito; la nota queda como estaba. Con [version], solo si ese es
     * el borrador que hay: el de otra pantalla no es de quien descarta.
     *
     * @throws IOException si la nota quedó a medias y no se pudo devolver; no se olvida nada.
     */
    @Synchronized
    fun discard(note: String, version: Long? = null) {
        pending(note)?.let(writer::discard)
        if (version == null || load(note)?.version == version) forget(note)
    }

    /** Guarda [draft]; con [answers], lo que se eligió en cada choque. */
    @Synchronized
    fun save(draft: NoteDraft, answers: Rewrite.Answers? = null): EditorResult {
        var latest = draft
        var kept = false
        try {
            // Lo de una vez anterior pudo quedar en la nota: entonces se parte de ahí.
            resolve(draft.note)?.let { saved -> if (saved.base.contentEquals(draft.base)) latest = draft.after(saved.text) }
            var full: IOException? = null
            try {
                latest = put(latest)
                kept = true
            } catch (e: IOException) {
                // Sin lugar para el borrador puede haberlo para la nota: [writer] la anota antes de tocarla.
                full = e
            }
            // Si la reemplazan justo al escribir, se junta otra vez con lo que llegó.
            repeat(ATTEMPTS) {
                val result = attempt(latest, answers) ?: return@repeat
                return when {
                    kept || result is EditorResult.Saved || result is EditorResult.Conflict -> result
                    result is EditorResult.NotSaved -> EditorResult.NotSaved(result.cause ?: full?.message, kept = false)
                    else -> EditorResult.NotSaved(full?.message, kept = false)
                }
            }
            return EditorResult.NotSaved(null, kept)
        } catch (e: IOException) {
            return EditorResult.NotSaved(e.message, kept)
        }
    }

    /** `null` si otro programa cambió la nota a la mitad: vale intentar de nuevo. */
    private fun attempt(draft: NoteDraft, answers: Rewrite.Answers?): EditorResult? {
        var saved: EditorResult.Saved? = null
        fun saved(edit: PendingEdit) {
            val mixed = !edit.before.contentEquals(draft.base)
            saved = EditorResult.Saved(edit.after, if (mixed) Joined(draft, edit.before, edit.after) else null)
            forget(draft.note)
        }
        return when (val result = writer.save(draft.note, Rewrite(draft.base, draft.text, answers, draft.ask), ::saved)) {
            SaveResult.Saved -> saved
            SaveResult.Same -> {
                forget(draft.note)
                writer.read(draft.note)?.let { EditorResult.Saved(it, null) } ?: EditorResult.Gone
            }
            is SaveResult.Conflict -> EditorResult.Conflict(result.merged, result.theirs)
            SaveResult.Gone -> EditorResult.Gone
            is SaveResult.NotEditable -> EditorResult.NotEditable(result.reason)
            SaveResult.Changed, is SaveResult.Unresolved -> EditorResult.NotSaved(null)
            is SaveResult.Unfinished -> when (writer.recover(result.edit) { saved(result.edit) }) {
                Recovery.Saved -> saved
                // Comprobado que la nota no quedó a medias; lo escrito está en el borrador.
                Recovery.Changed -> null.also { release(result.edit) }
                Recovery.Gone -> EditorResult.Gone.also { release(result.edit) }
                Recovery.NotApplied -> EditorResult.NotSaved(result.cause?.message).also { release(result.edit) }
            }
        }
    }

    /**
     * Deshace una mezcla: la nota vuelve a como llegó y lo escrito, a borrador,
     * que ahora preguntará. Lo que se escribió después, que es [now] o el
     * borrador que haya, va con lo demás: [since] es de donde parte [now], que no
     * es la mezcla si la pantalla todavía no la había leído. Con [version], va
     * también el borrador que haya si no es ese, que es de otra pantalla.
     * `false` si la nota ya es otra o no se pudo: entonces no cambia nada.
     */
    @Synchronized
    fun undo(joined: Joined, now: String? = null, since: ByteArray? = null, version: Long? = null): Boolean {
        val note = joined.draft.note
        val before = load(note)
        val origin = NoteLines.of(since ?: before?.base?.takeIf { now == null } ?: joined.after)
        val newest = now ?: before?.text
        val mine = joined.draft.text
        val text = if (newest == null || origin == null || newest == origin.text) mine else replay(origin, newest, mine)
        val result = try {
            // Primero el borrador: si algo falla después, lo escrito está en los dos sitios.
            val draft = NoteDraft(note, joined.draft.base, text, joined.draft.cursor, ask = true)
            val foreign = before != null && now != null && version != null && before.version != version
            store(if (foreign) join(draft, before!!) else draft)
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
            // No se tocó: la mezcla sigue en la nota, y el borrador que había, también.
            else -> false.also {
                try {
                    if (before != null) store(before) else forget(note)
                } catch (_: IOException) {
                    // Queda el nuevo, que lo tiene todo.
                }
            }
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

    /** Lo que cambió de [from] a [to], puesto en [onto]. Lo que no tenga dónde ir se agrega ahí cerca. */
    private fun replay(from: NoteLines, to: String, onto: String): String {
        val target = NoteLines.of(onto.toByteArray()) ?: return to
        return NoteLines.of(NoteMerge.merge(from, to, target).replayed())?.text ?: to
    }

    /**
     * La nota [from] ahora es [to]: se eligió otra carpeta, que también la
     * tiene. Lo que estuviera sin guardar va con ella; si allá ya había algo, se suma.
     */
    @Synchronized
    fun move(from: String, to: String) {
        writer.move(from, to)
        appender.move(from, to)
        val draft = load(from) ?: return
        put(NoteDraft(to, draft.base, draft.text, draft.cursor, draft.ask))
        forget(from)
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
     * Devuelve lo que sí quedó: de ahí parte lo que se haya escrito después.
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
        val from = load(note)?.base ?: edit.before
        val result = writer.recover(edit) { landed(edit) }
        if (result == Recovery.Changed && arrived(edit)) {
            // Sí quedó, y otro equipo siguió después.
            landed(edit)
            writer.discard(edit)
        } else if (result != Recovery.Saved) {
            release(edit)
            return null
        }
        return NoteDraft(note, from, edit.text, 0)
    }

    /** Si todo lo que agregaba [edit] está en la nota de ahora. */
    private fun arrived(edit: PendingEdit): Boolean {
        fun lines(note: ByteArray?) = note?.let(NoteLines::of)?.lines?.map { it.text }?.filter { it.isNotBlank() }.orEmpty().groupingBy { it }.eachCount()
        val before = lines(edit.before)
        val added = lines(edit.after).mapValues { (line, n) -> n - (before[line] ?: 0) }.filterValues { it > 0 }
        val now = lines(writer.read(edit.note))
        return added.isNotEmpty() && added.all { (line, n) -> (now[line] ?: 0) >= (before[line] ?: 0) + n }
    }

    /** Lo de [edit] está en la nota: en el borrador queda, si acaso, lo que se escribió después. */
    private fun landed(edit: PendingEdit) {
        val draft = load(edit.note) ?: return
        if (draft.text == edit.text) forget(edit.note) else drafts.save(draft.after(edit.text))
    }

    /**
     * Quita la anotación de [edit], que no quedó en la nota. Antes, que lo
     * escrito esté en un borrador: si no hay o no se puede leer (un apagón), la
     * anotación es la única copia.
     */
    private fun release(edit: PendingEdit) {
        val after = NoteLines.of(edit.after)
        if (edit.kind == PendingEdit.Kind.Rewrite && load(edit.note) == null && after != null) {
            store(NoteDraft(edit.note, edit.before, after.text, 0))
        }
        writer.discard(edit)
    }

    private fun pending(note: String) = writer.unresolved().firstOrNull { it.note == note && it.kind != PendingEdit.Kind.Append }

    private fun load(note: String): NoteDraft? = drafts.load(note).also { if (it == null) versions -= note else versions[note] = it.version }

    private fun forget(note: String) {
        drafts.remove(note)
        versions -= note
    }

    private fun put(draft: NoteDraft): NoteDraft {
        // Quien leyó la última la reemplaza; con otra, se suman.
        if (versions[draft.note].let { it != null && it == draft.version }) return store(draft)
        val now = load(draft.note)
        return store(if (now == null || now.version == draft.version) draft else join(now, draft))
    }

    private fun store(draft: NoteDraft): NoteDraft {
        // Una que no se repite: contando, tras guardar y empezar otro, dos borradores distintos tendrían el mismo número.
        val next = draft.with(version = Random.nextLong())
        drafts.save(next)
        versions[draft.note] = next.version
        return next
    }

    /** Lo que se escribió en [draft], puesto en [now], que es de otra pantalla. */
    private fun join(now: NoteDraft, draft: NoteDraft): NoteDraft {
        val base = NoteLines.of(draft.base)
        val theirs = NoteLines.of(now.text.toByteArray())
        val text = if (base == null || theirs == null) {
            now.text + "\n" + draft.text
        } else {
            val merged = NoteMerge.merge(base, draft.text, theirs)
            NoteLines.of(merged.bytes(merged.conflicts.map { MergeChoice.Both }))?.text ?: (now.text + "\n" + draft.text)
        }
        return NoteDraft(now.note, now.base, text, draft.cursor, now.ask || draft.ask, now.version)
    }

    private companion object {
        const val ATTEMPTS = 3
    }
}
