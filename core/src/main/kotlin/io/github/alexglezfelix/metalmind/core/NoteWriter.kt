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
 * 4. se escribe solo desde donde cambia, y se baja a disco;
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
        journal.get(note)?.let { if (recover(it) != Recovery.Saved) return SaveResult.Unresolved(it) }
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
            try {
                when (overwrite(note, before, after)) {
                    Overwrite.Written -> {
                        if (files.read(note)?.contentEquals(after) != true) return SaveResult.Unfinished(pending, null)
                        onSaved(pending)
                        journal.remove(note)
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
    fun unresolved(): List<PendingEdit> = journal.all()

    /**
     * Cómo quedó una edición sin terminar. Solo escribe si la nota es una
     * mezcla exacta de lo de antes y lo de después, que es como la deja la app
     * si muere a la mitad: entonces la completa.
     *
     * [onSaved], como en [save], si la nota tiene la edición.
     *
     * @throws IOException si no se pudo leer o completar; sigue anotada.
     */
    @Synchronized
    fun recover(edit: PendingEdit, onSaved: () -> Unit = {}): Recovery {
        val now = files.read(edit.note)
        if (now != null && isPartial(now, edit.before, edit.after)) overwrite(edit.note, now, edit.after)
        val result = files.read(edit.note)
        return when {
            result == null -> Recovery.Gone
            result.contentEquals(edit.after) -> {
                onSaved()
                journal.remove(edit.note)
                Recovery.Saved
            }
            result.contentEquals(edit.before) -> Recovery.NotApplied
            else -> Recovery.Changed
        }
    }

    /** Olvida una edición sin terminar, con lo que se había escrito. La nota queda como esté. */
    @Synchronized
    fun discard(edit: PendingEdit) = journal.remove(edit.note)

    private enum class Overwrite { Written, Changed, Gone }

    /** Pone [new] en la nota si todavía dice [expected]. */
    private fun overwrite(note: String, expected: ByteArray, new: ByteArray): Overwrite {
        val file = files.open(note) ?: return Overwrite.Gone
        file.use {
            if (!it.read().contentEquals(expected)) return Overwrite.Changed
            val from = firstDifference(expected, new)
            var to = new.size
            // Del mismo largo, lo del final que no cambia tampoco se escribe: una casilla es un byte.
            if (new.size == expected.size) while (to > from && new[to - 1] == expected[to - 1]) to--
            if (to > from) it.write(from, new.copyOfRange(from, to))
            // Al final: hasta aquí, lo viejo que sobra sigue en la nota y se reconoce.
            if (new.size < expected.size) it.truncate(new.size)
            it.sync()
        }
        return Overwrite.Written
    }

    companion object {
        private const val ATTEMPTS = 3

        /**
         * Si [now] es [after] hasta algún punto y [before] desde ahí, sin ser
         * ninguna de las dos: lo que deja [overwrite] cortado a la mitad.
         */
        internal fun isPartial(now: ByteArray, before: ByteArray, after: ByteArray): Boolean {
            if (now.contentEquals(before) || now.contentEquals(after)) return false
            val written = firstDifference(now, after)
            // Más larga que antes, solo puede serlo por lo nuevo.
            if (now.size > before.size) return written == now.size
            if (now.size < before.size) return false
            return (written until now.size).all { now[it] == before[it] }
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
