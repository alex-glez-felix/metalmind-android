package io.github.alexglezfelix.metalmind.core

import java.io.Closeable
import java.io.IOException

/** Los archivos de las notas que ya existen. En la app, por SAF. */
interface NoteFiles {
    /**
     * Lo que hay ahora en la nota, o `null` si ya no está. De una enorme basta
     * con más de [NoteEditor.MAX_NOTE_BYTES].
     */
    @Throws(IOException::class)
    fun read(note: String): ByteArray?

    /** La nota para leerla y escribirla, sin vaciarla; `null` si ya no está: nunca la crea. */
    @Throws(IOException::class)
    fun open(note: String): NoteHandle?
}

/**
 * Una nota abierta. Si otro programa la reemplaza con un rename, esto sigue
 * siendo el archivo de antes: lo que se escriba no llega al nuevo.
 */
interface NoteHandle : Closeable {
    fun read(): ByteArray
    fun write(at: Int, bytes: ByteArray)
    fun truncate(size: Int)

    /** Baja lo escrito a disco. */
    fun sync()
}

/** Una edición empezada: con esto se sabe cómo quedó si la app muere a la mitad. */
class PendingEdit(
    val note: String,
    /** Lo que se escribió en el teléfono, para no perderlo. */
    val text: String,
    val before: ByteArray,
    val after: ByteArray,
    val kind: Kind = Kind.Append,
) {
    /** Quién la empezó, que es quien sabe qué hacer si no terminó. El orden se guarda en [FileEditJournal]. */
    enum class Kind {
        /** [NoteAppender]: [text] es lo que se agregaba. */
        Append,

        /** El editor: [text] es la nota entera. */
        Rewrite,

        /** El editor, al deshacer una mezcla. */
        Restore,

        /** Los campos de la página de un tag. */
        Page,

        /** Una casilla. */
        Check,
    }
}

/** Dónde se anotan las ediciones empezadas; una por nota. */
interface EditJournal {
    fun put(edit: PendingEdit)
    fun get(note: String): PendingEdit?
    fun all(): List<PendingEdit>
    fun remove(note: String)
}

sealed interface SaveResult {
    /** La nota quedó editada, y se comprobó leyéndola otra vez. */
    data object Saved : SaveResult

    /** La edición no cambiaba nada. */
    data object Same : SaveResult

    /** La nota ya no es la que se vio; no se tocó. */
    data object Changed : SaveResult

    /** La nota ya no está; no se volvió a crear. */
    data object Gone : SaveResult

    data class NotEditable(val reason: EditResult.Reason) : SaveResult

    /** Los dos lados cambiaron lo mismo; no se tocó. Ver [EditResult.Conflict]. */
    class Conflict(val merged: MergedNote, val theirs: ByteArray) : SaveResult

    /** Hay una edición anterior de esta nota sin resolver; no se tocó. */
    class Unresolved(val edit: PendingEdit) : SaveResult

    /**
     * Se empezó a escribir y no quedó como debía: falló ([cause]) u otro
     * programa cambió la nota mientras tanto. [NoteWriter.recover] dice cómo quedó.
     */
    class Unfinished(val edit: PendingEdit, val cause: IOException?) : SaveResult
}

enum class Recovery {
    /** La nota tiene la edición: ya estaba entera, o se completó. Ya no está anotada. */
    Saved,

    /** La nota está como antes de editarla. */
    NotApplied,

    /** La nota dice otra cosa: la cambió otro programa. No se tocó. */
    Changed,

    /** La nota ya no está. */
    Gone,
}

/**
 * Edita notas que ya existen (docs/edicion.md §2). En el almacenamiento de
 * Android no se puede reemplazar un archivo de una vez, así que:
 *
 * 1. se lee la nota y se aplica la edición a lo recién leído;
 * 2. se anota en [journal] lo de antes y lo de después;
 * 3. se abre una sola vez y se comprueba, por ahí mismo, que siga igual;
 * 4. se escribe solo desde donde cambia, y se baja a disco; lo que crece, primero;
 * 5. se vuelve a leer por su nombre. Si dice lo que debe, se borra la anotación.
 *
 * Usa el disco: fuera del hilo principal.
 */
class NoteWriter(private val files: NoteFiles, private val journal: EditJournal) {
    /**
     * [onSaved] corre con la edición ya comprobada en la nota y todavía
     * anotada: si la app muere ahí, al recuperar vuelve a correr.
     *
     * @throws IOException si no se pudo ni empezar; la nota no se tocó.
     */
    @Synchronized
    fun save(note: String, edit: NoteEdit, onSaved: (PendingEdit) -> Unit = {}): SaveResult {
        unmoved[note]?.let { move(it, note) }
        pending(note)?.let { if (recover(it) != Recovery.Saved) return SaveResult.Unresolved(it) }
        // Agregar vale en cualquier versión: si cambió justo ahora, se intenta sobre la nueva.
        repeat(ATTEMPTS) {
            val before = files.read(note) ?: return SaveResult.Gone
            val after = when (val result = NoteEditor.apply(before, edit)) {
                is EditResult.Edited -> result.note
                EditResult.Same -> return SaveResult.Same
                EditResult.Changed -> return SaveResult.Changed
                is EditResult.NotEditable -> return SaveResult.NotEditable(result.reason)
                is EditResult.Conflict -> return SaveResult.Conflict(result.merged, result.theirs)
            }
            val pending = PendingEdit(note, edit.text, before, after, edit.kind)
            journal.put(pending)
            done -= note
            started[note] = pending
            try {
                when (overwrite(note, before, after)) {
                    Overwrite.Written -> {
                        if (files.read(note)?.contentEquals(after) != true) return SaveResult.Unfinished(pending, null)
                        onSaved(pending)
                        finish(pending)
                        return SaveResult.Saved
                    }
                    Overwrite.Gone -> {
                        journal.remove(note)
                        return SaveResult.Gone
                    }
                    // No se escribió nada: a leerla otra vez.
                    Overwrite.Changed -> journal.remove(note)
                }
            } catch (e: IOException) {
                return SaveResult.Unfinished(pending, e)
            }
        }
        return SaveResult.Changed
    }

    /** La nota como está ahora; `null` si ya no está. */
    fun read(note: String): ByteArray? = files.read(note)

    /** Las ediciones que no se sabe si terminaron. */
    @Synchronized
    fun unresolved(): List<PendingEdit> = journal.all().filterNot(::isDone)

    private fun pending(note: String) = journal.get(note)?.takeUnless(::isDone)

    /** Las que quedaron en su nota, comprobadas y dichas, y que no se pudieron quitar de [journal]. */
    private val done = HashMap<String, PendingEdit>()

    /** La nota ya tiene [edit]: que falle quitar la anotación no la hace menos guardada. */
    private fun finish(edit: PendingEdit) {
        started -= edit.note
        done[edit.note] = edit
        isDone(edit)
    }

    /** Lo de [edit] está en su nota, aunque ya no sea la única que la cambió: quien lo sabe es quien lo escribió. */
    @Synchronized
    internal fun landed(edit: PendingEdit) = finish(edit)

    /** Si solo falta quitar la anotación de [edit]; lo intenta otra vez. */
    private fun isDone(edit: PendingEdit): Boolean {
        val known = done[edit.note] ?: return false
        if (!known.after.contentEquals(edit.after) || !known.before.contentEquals(edit.before)) return false
        try {
            journal.remove(edit.note)
            done -= edit.note
        } catch (_: IOException) {
            // La próxima vez.
        }
        return true
    }

    /** De qué dirección falta traer lo anotado: hasta entonces la nota puede estar a medias sin que se sepa. */
    private val unmoved = HashMap<String, String>()

    /**
     * Lo anotado de [from] pasa a ser de [to]: es la misma nota, en otra carpeta
     * elegida.
     *
     * @throws IOException si no se pudo; [save] no escribe en [to] sin lograrlo.
     */
    @Synchronized
    fun move(from: String, to: String) {
        unmoved -= from
        unmoved[to] = from
        bring(from, to)
        unmoved -= to
    }

    private fun bring(from: String, to: String) {
        val edit = journal.get(from) ?: return
        // Si allá quedó algo a medias, eso va primero.
        if (journal.get(to) != null) return
        journal.put(PendingEdit(to, edit.text, edit.before, edit.after, edit.kind))
        journal.remove(from)
    }

    /**
     * Cómo quedó una edición sin terminar. Solo escribe si la nota es una
     * mezcla exacta de lo de antes y lo de después, que es como la deja la app
     * si muere a la mitad: entonces la completa o, si no se puede (sin
     * espacio), la devuelve a como estaba.
     *
     * [onSaved], como en [save], si la nota tiene la edición; si no se da, el
     * de quien la empezó ([own]).
     *
     * @throws IOException si no se pudo leer, completar ni devolver; sigue anotada.
     */
    @Synchronized
    fun recover(edit: PendingEdit, onSaved: (() -> Unit)? = null): Recovery {
        val now = files.read(edit.note)
        if (now != null && isTorn(edit, now)) {
            try {
                overwrite(edit.note, now, edit.after)
            } catch (e: IOException) {
                try {
                    putBefore(edit)
                } catch (second: IOException) {
                    e.addSuppressed(second)
                    throw e
                }
            }
        }
        val result = files.read(edit.note)
        return when {
            result == null -> Recovery.Gone
            result.contentEquals(edit.after) -> {
                if (onSaved != null) onSaved() else owners.forEach { it(edit) }
                finish(edit)
                Recovery.Saved
            }
            result.contentEquals(edit.before) -> Recovery.NotApplied
            isTorn(edit, result) -> throw IOException("la nota quedó a medias")
            else -> Recovery.Changed
        }
    }

    /** Quienes guardan lo escrito, para que se enteren si otro recupera su edición y resulta que sí quedó. */
    private val owners = ArrayList<(PendingEdit) -> Unit>()

    @Synchronized
    fun own(onSaved: (PendingEdit) -> Unit) {
        owners += onSaved
    }

    /**
     * Olvida una edición sin terminar, y la nota vuelve a como estaba: si quedó
     * a medias, o entera sin que se llegara a saber. `false` si la nota dice
     * otra cosa: entonces no la toca, y sigue anotada, porque puede ser la única
     * copia de lo que ya decía. Quien la guarde en otro lado, [forget].
     *
     * @throws IOException si no se pudo devolver; sigue anotada.
     */
    @Synchronized
    fun discard(edit: PendingEdit): Boolean {
        val now = files.read(edit.note)
        if (now != null && !now.contentEquals(edit.before)) {
            // Aquí no hay duda: se pidió que lo mío no quede.
            if (!now.contentEquals(edit.after) && !isPartial(now, edit.before, edit.after)) return false
            overwrite(edit.note, now, edit.before)
            val left = files.read(edit.note)
            if (left != null && !left.contentEquals(edit.before)) {
                if (left.contentEquals(edit.after) || isPartial(left, edit.before, edit.after)) throw IOException("la nota quedó a medias")
                return false
            }
        }
        journal.remove(edit.note)
        return true
    }

    /** Las que empezó este proceso: si quedaron a medias, fue aquí. */
    private val started = HashMap<String, PendingEdit>()

    /**
     * Si [now] es lo que dejó [edit] a la mitad. Tras un cierre, una nota con
     * renglones enteros de antes y de después, y sin que falte ninguno, también
     * puede ser de otro equipo, que deshizo una parte: esa no se toca.
     */
    private fun isTorn(edit: PendingEdit, now: ByteArray): Boolean {
        if (!isPartial(now, edit.before, edit.after)) return false
        val here = started[edit.note]
        val mine = here != null && here.before.contentEquals(edit.before) && here.after.contentEquals(edit.after)
        return mine || edit.kind == PendingEdit.Kind.Append && grows(now, edit) || !isWhole(now, edit.before, edit.after)
    }

    /** Lo de antes, y detrás el principio de lo agregado. */
    private fun grows(now: ByteArray, edit: PendingEdit) =
        firstDifference(now, edit.before) == edit.before.size && firstDifference(now, edit.after) == now.size

    /** Quita la anotación sin mirar la nota: lo que guardaba ya no hace falta, o está en otro lado. */
    @Synchronized
    fun forget(edit: PendingEdit) = journal.remove(edit.note)

    /** Devuelve a como estaba una nota a medias. Las demás no las toca. */
    private fun putBefore(edit: PendingEdit) {
        val now = files.read(edit.note) ?: return
        if (isTorn(edit, now)) overwrite(edit.note, now, edit.before)
    }

    private enum class Overwrite { Written, Changed, Gone }

    /** Pone [new] en la nota si todavía dice [expected]. Si falla, intenta dejarla como estaba. */
    private fun overwrite(note: String, expected: ByteArray, new: ByteArray): Overwrite {
        val file = files.open(note) ?: return Overwrite.Gone
        file.use {
            if (!it.read().contentEquals(expected)) return Overwrite.Changed
            try {
                put(it, expected, new)
            } catch (e: IOException) {
                try {
                    putBack(it, expected, new)
                } catch (second: IOException) {
                    // Sigue anotada, y se reconoce al recuperar.
                    e.addSuppressed(second)
                }
                throw e
            }
        }
        return Overwrite.Written
    }

    /**
     * De [old] a [new], en un orden en el que no se pierde lo que ya había: lo
     * que crece va primero, detrás de lo viejo. Si no hay espacio falla ahí,
     * con todo lo de antes entero.
     */
    private fun put(file: NoteHandle, old: ByteArray, new: ByteArray) {
        if (new.size > old.size) {
            file.write(old.size, new.copyOfRange(old.size, new.size))
            file.sync()
        }
        val from = firstDifference(old, new)
        var to = minOf(old.size, new.size)
        // Lo que sigue igual en su sitio tampoco se escribe: una casilla es un byte.
        while (to > from && new[to - 1] == old[to - 1]) to--
        if (to > from) file.write(from, new.copyOfRange(from, to))
        // Al final: hasta aquí, lo viejo que sobra sigue en la nota y se reconoce.
        if (new.size < old.size) file.truncate(new.size)
        file.sync()
    }

    /** Lo que dejó [put] a medias vuelve a ser [old]; cualquier otra cosa no la escribió la app. */
    private fun putBack(file: NoteHandle, old: ByteArray, new: ByteArray) {
        val now = file.read()
        if (!isPartial(now, old, new)) return
        val from = firstDifference(now, old)
        // Cabe: ese lugar ya era de la nota.
        if (from < old.size) file.write(from, old.copyOfRange(from, old.size))
        if (now.size > old.size) file.truncate(old.size)
        file.sync()
    }

    companion object {
        private const val ATTEMPTS = 3

        /**
         * Si [now] pudo dejarla la app a la mitad, sin ser ninguna de las dos:
         * cada byte es, en su sitio, el de [before] o el de [after]. No importa
         * en qué orden: entre fallar, devolverla, morir y volver a empezar
         * quedan pedazos de una y de otra en cualquier parte.
         */
        internal fun isPartial(now: ByteArray, before: ByteArray, after: ByteArray): Boolean {
            if (now.contentEquals(before) || now.contentEquals(after)) return false
            if (now.size < minOf(before.size, after.size) || now.size > maxOf(before.size, after.size)) return false
            return now.indices.all { i -> i < before.size && now[i] == before[i] || i < after.size && now[i] == after[i] }
        }

        /**
         * Si [now] la pudo dejar alguien: cada renglón es uno de [before] o de
         * [after], ni uno de más, están los que tienen las dos, y en su orden.
         */
        internal fun isWhole(now: ByteArray, before: ByteArray, after: ByteArray): Boolean {
            // Cortada entre el `\r` y el `\n`.
            if (now.lastOrNull() == '\r'.code.toByte()) return false
            // Ni el BOM ni el salto hacen distinto un renglón.
            fun lines(note: ByteArray) = String(note).removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
            val here = lines(now)
            val sides = listOf(lines(before), lines(after))
            val (old, new) = sides.map { side -> side.groupingBy { it }.eachCount() }
            val count = here.groupingBy { it }.eachCount()
            if (count.any { (line, n) -> n > maxOf(old[line] ?: 0, new[line] ?: 0) }) return false
            if (old.any { (line, n) -> minOf(n, new[line] ?: 0) > (count[line] ?: 0) }) return false
            return sides.all { side ->
                val left = side.iterator()
                here.filter(side.toHashSet()::contains).all { line -> left.asSequence().any { it == line } }
            }
        }

        private fun firstDifference(a: ByteArray, b: ByteArray): Int {
            val size = minOf(a.size, b.size)
            for (i in 0 until size) if (a[i] != b[i]) return i
            return size
        }

        private val NoteEdit.kind: PendingEdit.Kind
            get() = when (this) {
                is Rewrite -> PendingEdit.Kind.Rewrite
                is NoteEdit.Restore -> PendingEdit.Kind.Restore
                is NoteEdit.PageFields -> PendingEdit.Kind.Page
                is NoteEdit.Check -> PendingEdit.Kind.Check
                is NoteEdit.Append, is NoteEdit.ReplaceLine -> PendingEdit.Kind.Append
            }

        private val NoteEdit.text: String
            get() = when (this) {
                is NoteEdit.Append -> text
                is NoteEdit.ReplaceLine -> new
                is Rewrite -> text
                // Lo escrito está en su borrador.
                is NoteEdit.Restore -> ""
                // Se elige o se toca otra vez en un momento.
                is NoteEdit.PageFields, is NoteEdit.Check -> ""
            }
    }
}
