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

    /** Se tocó lo mismo en los dos lados. El archivo sigue como llegó y lo escrito, con [kept], en borrador; si no, solo en la pantalla. */
    class Conflict(val merged: MergedNote, val theirs: ByteArray, val kept: Boolean = true) : EditorResult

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

    /** Qué decía lo de quien tiene cada versión: lo que ya se sumó de alguien no se suma otra vez. */
    private val known = HashMap<String, LinkedHashMap<Long, String>>()

    /** De qué parte ahora quien tiene cada versión, si lo suyo llegó a la nota y no se le pudo decir (un fallo después). */
    private val rebased = LinkedHashMap<Long, Rebase>()

    /** De una mezcla que al final no se separó, sin espacio ni para volver a dejar el borrador de antes: el que quedó, y el que vale. */
    private val stale = HashMap<Long, NoteDraft>()

    private fun rebased(draft: NoteDraft) = rebased[draft.version]?.apply(draft) ?: draft

    init {
        writer.own { edit -> if (edit.kind == PendingEdit.Kind.Rewrite) landed(edit) }
    }

    /** La nota para editarla: su borrador si lo hay, o como está. `null` si ya no está. */
    @Synchronized
    fun open(note: String): Opened? {
        resolve(note)
        load(note)?.let {
            know(it, it.version)
            return Opened.Draft(it, unsaved = true)
        }
        val bytes = writer.read(note) ?: return null
        if (bytes.size > NoteEditor.MAX_NOTE_BYTES) return Opened.NotEditable(EditResult.Reason.TooBig)
        val lines = NoteLines.of(bytes) ?: return Opened.NotEditable(EditResult.Reason.NotText)
        return Opened.Draft(NoteDraft(note, bytes, lines.text, 0, version = NoteDraft.newVersion()), unsaved = false)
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
    fun keep(draft: NoteDraft): NoteDraft = put(rebased(draft))

    /**
     * Olvida lo escrito; la nota queda como estaba, también si se había dicho
     * que no se guardó y sí quedó. Con [version], solo si ese es el borrador que
     * hay: el de otra pantalla no es de quien descarta.
     *
     * @throws IOException si la nota quedó a medias y no se pudo devolver; no se olvida nada.
     */
    @Synchronized
    fun discard(note: String, version: Long? = null) {
        val edit = pending(note)
        val restored = edit == null || writer.discard(edit)
        if (version == null || load(note)?.version == version) forget(note)
        if (edit == null || restored) return
        // La nota dice otra cosa. Si le falta algo que tenía, la anotación es la única copia.
        writer.read(note)?.let { bytes -> if (missing(edit, NoteLines.of(bytes))) rescue(edit, bytes, String(edit.before)) }
        writer.forget(edit)
    }

    /** Guarda [draft]; con [answers], lo que se eligió en cada choque. */
    @Synchronized
    fun save(draft: NoteDraft, answers: Rewrite.Answers? = null): EditorResult {
        var latest = rebased(draft)
        var kept = false
        try {
            // Lo de una vez anterior pudo quedar en la nota: entonces se parte de ahí.
            resolve(draft.note)?.let {
                latest = it.apply(latest)
                rebased[draft.version] = Rebase(draft.base, latest.base)
                while (rebased.size > KNOWN) rebased -= rebased.keys.first()
            }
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
                val result = attempt(latest, answers)
                if (result == null) {
                    latest = load(draft.note) ?: latest
                    return@repeat
                }
                return when {
                    result is EditorResult.Conflict -> EditorResult.Conflict(result.merged, result.theirs, kept)
                    kept || result is EditorResult.Saved -> result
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
                // Sin fallo, lo escrito llegó entero y otro programa puso la suya después.
                Recovery.Changed -> null.also { changed(result.edit, torn = result.cause != null) }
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
        val text = if (newest == null || origin == null || newest == origin.text) mine else replay(origin.text, newest, mine)
        var left: NoteDraft? = null
        val result = try {
            // Primero el borrador: si algo falla después, lo escrito está en los dos sitios.
            val draft = NoteDraft(note, joined.draft.base, text, joined.draft.cursor, ask = true)
            val foreign = before != null && now != null && version != null && before.version != version
            left = store(if (foreign) join(draft, before!!) else draft)
            writer.save(note, NoteEdit.Restore(NoteVersion.of(joined.after), joined.before))
        } catch (_: IOException) {
            SaveResult.Changed
        }
        return when (result) {
            SaveResult.Saved -> true
            // Se empezó a escribir: lo escrito se queda en borrador pase lo que pase.
            is SaveResult.Unfinished -> try {
                val recovered = writer.recover(result.edit)
                if (recovered != Recovery.Saved) settle(result.edit, recovered, torn = result.cause != null)
                recovered == Recovery.Saved
            } catch (_: IOException) {
                false
            }
            // No se tocó: la mezcla sigue en la nota, y el borrador que había, también.
            else -> false.also {
                try {
                    if (before != null) store(before) else forget(note)
                } catch (_: IOException) {
                    // Queda el nuevo, que lo tiene todo.
                    if (before != null) left?.let { stale[it.version] = before }
                }
            }
        }
    }

    /**
     * Cambia campos de la página [note]. Lo que se estuviera editando en ella
     * sigue en su borrador, que al guardarse se junta con esto.
     *
     * @throws IOException si no se pudo escribir.
     */
    @Synchronized
    fun changePage(note: String, edit: NoteEdit.PageFields): SaveResult {
        resolve(note)
        val result = writer.save(note, edit)
        if (result !is SaveResult.Unfinished) return result
        val recovered = writer.recover(result.edit)
        if (recovered == Recovery.Saved) return SaveResult.Saved
        settle(result.edit, recovered, torn = result.cause != null)
        return if (recovered == Recovery.NotApplied) throw result.cause ?: IOException("no se pudo escribir") else SaveResult.Changed
    }

    /** Lo que cambió de [from] a [to], puesto en [onto]. Lo que no tenga dónde ir se agrega ahí cerca. */
    private fun replay(from: String, to: String, onto: String): String {
        val base = NoteLines.of(from.toByteArray()) ?: return to
        val target = NoteLines.of(onto.toByteArray()) ?: return to
        return NoteLines.of(NoteMerge.merge(base, to, target).replayed())?.text ?: to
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

    /** Lo que partía de [from] parte ahora de [to], que tiene lo que ya llegó a la nota. */
    private class Rebase(val from: ByteArray, val to: ByteArray) {
        fun apply(draft: NoteDraft) =
            if (from.contentEquals(draft.base)) NoteDraft(draft.note, to, draft.text, draft.cursor, draft.ask, draft.version) else draft
    }

    /** Cómo quedó lo que se estaba escribiendo en [note] cuando la app se cerró, y de qué parte ahora lo demás. */
    private fun resolve(note: String): Rebase? {
        appender.settle(note)
        val edit = pending(note) ?: return null
        val rewrite = edit.kind == PendingEdit.Kind.Rewrite
        val from = load(note)?.base ?: edit.before
        val result = writer.recover(edit) { if (rewrite) landed(edit) }
        // Un cierre pudo dejarla de cualquier modo.
        if (result != Recovery.Saved) return settle(edit, result, torn = true)
        return if (rewrite) Rebase(from, edit.text.toByteArray()) else null
    }

    /** [edit] no quedó en la nota: lo escrito, a un borrador, y se quita la anotación. */
    private fun settle(edit: PendingEdit, result: Recovery, torn: Boolean): Rebase? = when (result) {
        Recovery.Changed -> changed(edit, torn)
        // No se separó: lo escrito sigue en la nota, y no hace falta preguntar por ello.
        Recovery.NotApplied -> if (edit.kind == PendingEdit.Kind.Restore) changed(edit, torn = false) else null.also { release(edit) }
        else -> null.also { release(edit) }
    }

    /**
     * La nota no es la de antes de [edit] ni la de después. Casi siempre la
     * cambió otro equipo: de lo mío, lo que ya se ve en ella no se vuelve a
     * poner. Pero si pudo quedar rota ([torn]) y le falta algo que tenía y nadie
     * quitó aquí, todo va a un borrador que pregunta.
     */
    private fun changed(edit: PendingEdit, torn: Boolean): Rebase? {
        val note = edit.note
        val bytes = writer.read(note)
        val now = bytes?.let(NoteLines::of)
        val draft = load(note)
        if (bytes != null && torn && missing(edit, now)) {
            // Al deshacer una mezcla, la que lo tiene todo es la de antes.
            val whole = String(if (edit.kind == PendingEdit.Kind.Restore) edit.before else edit.after)
            val written = NoteLines.of(whole.toByteArray())?.text ?: whole
            val typedFrom = draft?.let { if (edit.kind == PendingEdit.Kind.Rewrite) edit.text else NoteLines.of(it.base)?.text }
            rescue(edit, bytes, if (draft == null || typedFrom == null) written else replay(typedFrom, draft.text, written), draft)
            writer.forget(edit)
            return null
        }
        val mine = edit.kind == PendingEdit.Kind.Rewrite || edit.kind == PendingEdit.Kind.Restore && draft != null
        val base = NoteLines.of(draft?.base ?: edit.before)
        if (now == null || base == null || !mine) {
            release(edit)
            return null
        }
        val after = NoteLines.of(edit.after)?.text ?: edit.text
        val left = draft ?: NoteDraft(note, edit.before, after, 0, version = NoteDraft.newVersion())
        val sent = if (edit.kind == PendingEdit.Kind.Rewrite && draft != null) edit.text else left.text
        val rebase = Rebase(left.base, arrived(base, sent, now, bytes))
        // Con la misma versión: es lo mismo, contado desde otro sitio.
        if (left.text == NoteLines.of(rebase.to)?.text) forget(note) else save(rebase.apply(left))
        writer.forget(edit)
        return rebase
    }

    /** Si a [now] le falta algún renglón que tenía antes de [edit] y que [edit] no quitaba. */
    private fun missing(edit: PendingEdit, now: NoteLines?): Boolean {
        val before = count(NoteLines.of(edit.before) ?: return false)
        val after = count(NoteLines.of(edit.after) ?: return false)
        val left = now?.let(::count).orEmpty()
        return before.any { (line, n) -> minOf(n, after[line] ?: 0) > (left[line] ?: 0) }
    }

    /**
     * Deja [text] en un borrador que pregunta por todo lo que sea distinto de
     * la nota de ahora, [bytes]. Lo que solo está en ella va también.
     */
    private fun rescue(edit: PendingEdit, bytes: ByteArray, text: String, draft: NoteDraft? = null) {
        val before = NoteLines.of(edit.before)
        val now = NoteLines.of(bytes)
        val clean = NoteLines.of(text.toByteArray())?.text ?: text
        val all = if (before == null || now == null) clean else replay(before.text, union(before, now), clean)
        store(NoteDraft(edit.note, if (now == null) edit.before else bytes, all, draft?.cursor ?: 0, ask = true))
    }

    /** Los renglones de [before] y además los que [now] agregó. */
    private fun union(before: NoteLines, now: NoteLines): String {
        val old = before.lines.map { it.text }
        val new = now.lines.map { it.text }
        val all = ArrayList<String>()
        var at = 0
        for (change in LineDiff.changes(old, new)) {
            all += old.subList(at, change.oldEnd)
            all += new.subList(change.newStart, change.newEnd)
            at = change.oldEnd
        }
        all += old.subList(at, old.size)
        return all.joinToString("\n")
    }

    /**
     * [base] con los cambios hacia [sent] que ya se ven en [now], de bytes
     * [bytes]. No se puede saber si llegaron de aquí o de otro equipo, y da
     * igual: puestos en la base, la mezcla no los repite ni los quita.
     */
    private fun arrived(base: NoteLines, sent: String, now: NoteLines, bytes: ByteArray): ByteArray {
        val old = base.lines.map { it.text }
        val new = sent.split('\n')
        // Cuántos hay de más en la nota, o de menos.
        val more = HashMap(count(now))
        for ((line, n) in count(base)) more[line] = (more[line] ?: 0) - n
        fun take(line: String, sign: Int): Boolean {
            val n = more[line] ?: 0
            if (n * sign <= 0) return false
            more[line] = n - sign
            return true
        }
        val out = ArrayList<NoteLine>()
        var at = 0
        for (change in LineDiff.changes(old, new)) {
            out += base.lines.subList(at, change.oldStart)
            at = change.oldEnd
            val removed = base.lines.subList(change.oldStart, change.oldEnd).map { it to (it.text.isNotBlank() && take(it.text, -1)) }
            val added = new.subList(change.newStart, change.newEnd).map { it to (it.isNotBlank() && take(it, 1)) }
            // Un renglón vacío va con los que lo acompañan.
            val told = removed.filter { it.first.text.isNotBlank() }.map { it.second } + added.filter { it.first.isNotBlank() }.map { it.second }
            val all = told.isNotEmpty() && told.all { it }
            for ((line, gone) in removed) if (!gone && !(all && line.text.isBlank())) out += line
            for ((line, there) in added) if (there || all && line.isBlank()) out += NoteLine(line, "")
        }
        out += base.lines.subList(at, base.lines.size)
        if (out.joinToString("\n") { it.text } == now.text) return bytes
        val end = base.lines.first().end.ifEmpty { "\n" }
        val lines = out.ifEmpty { listOf(NoteLine("", "")) }
        return NoteLines(base.bom, lines.mapIndexed { i, line -> NoteLine(line.text, if (i == lines.lastIndex) "" else line.end.ifEmpty { end }) }).bytes()
    }

    private fun count(note: NoteLines): Map<String, Int> = note.lines.map { it.text }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()

    /** Lo de [edit] está en la nota: en el borrador queda, si acaso, lo que se escribió después. */
    private fun landed(edit: PendingEdit) {
        val draft = load(edit.note) ?: return
        if (draft.text == edit.text) forget(edit.note) else save(draft.after(edit.text))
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
        if (!writer.discard(edit)) writer.forget(edit)
    }

    private fun pending(note: String) = writer.unresolved().firstOrNull { it.note == note && it.kind != PendingEdit.Kind.Append }

    private fun load(note: String): NoteDraft? = drafts.load(note)?.let { stale[it.version] ?: it }.also { if (it == null) versions -= note else versions[note] = it.version }

    private fun forget(note: String) {
        drafts.remove(note)
        versions -= note
        known -= note
    }

    private fun put(draft: NoteDraft): NoteDraft {
        // Quien leyó la última la reemplaza; con otra, se suman.
        val now = if (versions[draft.note] == draft.version) null else load(draft.note)
        if (now == null || now.version == draft.version) return store(draft).also { known[draft.note]?.remove(draft.version) }
        // De quien ya se había sumado algo, solo lo que escribió desde entonces.
        val last = known[draft.note]?.get(draft.version)
        val sum = if (last == null) join(now, draft) else NoteDraft(now.note, now.base, replay(last, draft.text, now.text), draft.cursor, now.ask || draft.ask)
        return store(sum).also { know(draft, draft.version) }
    }

    private fun store(draft: NoteDraft): NoteDraft {
        // Una que no se repite: contando, tras guardar y empezar otro, dos borradores distintos tendrían el mismo número.
        val next = draft.with(version = NoteDraft.newVersion())
        save(next)
        know(next, next.version)
        return next
    }

    /** Lo deja y lo vuelve a leer: de esto depende que se pueda cerrar la pantalla. */
    private fun save(draft: NoteDraft) {
        drafts.save(draft)
        val left = drafts.load(draft.note)
        if (left?.text != draft.text || !left.base.contentEquals(draft.base)) throw IOException("el borrador no quedó guardado")
        versions[draft.note] = draft.version
    }

    /** Quien tiene [version] escribe a partir de lo que dice [draft]. */
    private fun know(draft: NoteDraft, version: Long) {
        val texts = known.getOrPut(draft.note) { LinkedHashMap() }
        texts[version] = draft.text
        // Cada pantalla tiene una: con las últimas basta.
        while (texts.size > KNOWN) texts -= texts.keys.first()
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
        const val KNOWN = 8
    }
}
