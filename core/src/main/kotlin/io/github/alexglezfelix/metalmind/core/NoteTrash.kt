package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/**
 * Los archivos del vault, por su ruta dentro de él, para mandar una nota a la
 * papelera y regresarla. Nada de esto pisa un archivo. En la app, por SAF.
 */
interface TrashFiles {
    /** Lo que dice el archivo, entero; `null` si no está. */
    @Throws(IOException::class)
    fun read(path: String): ByteArray?

    /** Lo que hay en [folder], también sus carpetas; vacío si no existe. La raíz es la ruta vacía. */
    @Throws(IOException::class)
    fun names(folder: String): List<String>

    /** Crea [folder] y las de arriba, si faltan. */
    @Throws(IOException::class)
    fun ensureFolder(folder: String)

    /** Una carpeta nueva y vacía en [inside], con otro nombre si [name] ya estaba. Devuelve su ruta. */
    @Throws(IOException::class)
    fun newFolder(inside: String, name: String): String

    /** Mueve el archivo a [folder] de una sola vez y dice dónde quedó; `null`, sin tocarlo, si aquí no se puede mover. */
    @Throws(IOException::class)
    fun move(path: String, folder: String): String?

    /** Le cambia el nombre, sin moverlo de carpeta; `null` si aquí no se puede. */
    @Throws(IOException::class)
    fun rename(path: String, name: String): String?

    /** Crea el archivo y lo baja a disco. `false`, sin tocar nada, si ya hay uno. */
    @Throws(IOException::class)
    fun create(path: String, bytes: ByteArray): Boolean

    /** Borra un archivo, nunca una carpeta. */
    @Throws(IOException::class)
    fun delete(path: String)

    /** Borra [folder] si está vacía. */
    @Throws(IOException::class)
    fun removeEmpty(folder: String)
}

/** Una nota en la papelera: de dónde salió ([path]) y dónde está ([at]). */
data class TrashedNote(val path: String, val at: String)

sealed interface TrashResult {
    data class Sent(val note: TrashedNote) : TrashResult

    /** La nota ya no es la que se vio al preguntar; sigue en su sitio. */
    data object Changed : TrashResult

    /** Ya no estaba. */
    data object Gone : TrashResult
}

sealed interface RestoreResult {
    /** Volvió a [path]. */
    data class Restored(val path: String) : RestoreResult

    /** Hay otra en su sitio, que no se tocó. */
    data class Occupied(val note: TrashedNote) : RestoreResult

    /** Ya no está en la papelera. */
    data object Gone : RestoreResult

    /** No se pudo; sigue en la papelera. */
    data class Failed(val note: TrashedNote, val cause: String?) : RestoreResult
}

/**
 * La papelera del vault, `.trash/`, con la regla del escritorio (`trash` en
 * `metalmind-vault/src/ops.rs`): la nota va suelta en ella, sin sus carpetas, y si
 * el nombre está ocupado, `nota 1.md`, `nota 2.md`…
 *
 * En todo momento la nota está entera en algún sitio. Se mueve de una vez; si hay
 * que cambiarle el nombre, en una carpeta de paso dentro de la papelera, para que
 * ni aquí ni al regresarla se vea a medias. Donde no se puede mover, se copia, se
 * comprueba la copia y solo entonces se borra: si algo falla, sobra una.
 *
 * Usa el disco: fuera del hilo principal, y de a una cosa.
 */
class NoteTrash(private val files: TrashFiles) {
    /** La nota como está ahora, para preguntar por ella; `null` si ya no está. */
    fun look(path: String): NoteVersion? = files.read(path)?.let(NoteVersion::of)

    /**
     * Manda [path] a la papelera si todavía es [seen].
     *
     * @throws IOException si no se pudo; la nota sigue en su sitio, salvo que el
     * vault dejara de responder justo al moverla: entonces puede estar ya en la papelera.
     */
    fun send(path: String, seen: NoteVersion): TrashResult {
        val note = files.read(path) ?: return TrashResult.Gone
        if (NoteVersion.of(note) != seen) return TrashResult.Changed
        files.ensureFolder(FOLDER)
        val name = freeName(nameOf(path))
        val inside = if (name == nameOf(path)) FOLDER else files.newFolder(FOLDER, PASSING)
        val moved = try {
            move(path, inside)
        } catch (e: IOException) {
            tidy(inside)
            throw e
        }
        if (moved == null) {
            tidy(inside)
            return copyOut(path, note)
        }
        // Desde aquí ya está en la papelera: lo que falle no la pierde.
        val now = quietly { files.read(moved) }
        if (now != null && !now.contentEquals(note)) {
            // Cambió justo antes de moverla: a su sitio, salvo que ya haya llegado otra.
            val back = quietly { move(moved, folderOf(path)) }
            if (back != null) tidy(inside)
            if (back != null || quietly { files.read(path) } != null) return TrashResult.Changed
        }
        return TrashResult.Sent(TrashedNote(path, if (inside == FOLDER) moved else fromPassing(moved, name)))
    }

    /** Regresa [note] a donde estaba, sin pisar nada. */
    fun restore(note: TrashedNote): RestoreResult {
        var at = note.at
        fun left() = TrashedNote(note.path, if (folderOf(at) == FOLDER) at else quietly { fromPassing(at, freeName(nameOf(note.at))) } ?: at)
        try {
            val bytes = files.read(at) ?: return RestoreResult.Gone
            val folder = folderOf(note.path)
            val name = nameOf(note.path)
            if (folder.isNotEmpty()) files.ensureFolder(folder)
            if (files.names(folder).any { same(it, name) }) return RestoreResult.Occupied(note)
            if (nameOf(at) != name) {
                val passing = files.newFolder(FOLDER, PASSING)
                try {
                    move(at, passing)?.let { at = it }
                } finally {
                    if (folderOf(at) != passing) tidy(passing)
                }
                if (folderOf(at) == passing) at = rename(at, name) ?: at
            }
            if (nameOf(at) == name) {
                move(at, folder)?.let {
                    tidy(folderOf(at))
                    return RestoreResult.Restored(it)
                }
            }
            return when (replace(at, note.path, bytes)) {
                Replaced.Done -> RestoreResult.Restored(note.path).also { tidy(folderOf(at)) }
                Replaced.Changed -> throw IOException("cambió en la papelera")
                Replaced.Occupied -> RestoreResult.Occupied(left())
            }
        } catch (e: IOException) {
            return RestoreResult.Failed(left(), e.message)
        }
    }

    private fun copyOut(path: String, note: ByteArray): TrashResult {
        repeat(ATTEMPTS) {
            val at = join(FOLDER, freeName(nameOf(path)))
            return when (replace(path, at, note)) {
                Replaced.Done -> TrashResult.Sent(TrashedNote(path, at))
                Replaced.Changed -> TrashResult.Changed
                Replaced.Occupied -> return@repeat
            }
        }
        throw IOException("no hay un nombre libre en $FOLDER/")
    }

    private enum class Replaced {
        Done,

        /** [from] ya dice otra cosa: se queda, sin copia. */
        Changed,

        /** Ya hay algo donde iba la copia. */
        Occupied,
    }

    /**
     * Pasa [from], que dice [bytes], a [copy] sin poder moverlo: lo copia,
     * comprueba la copia y que [from] siga igual, y solo entonces lo borra.
     */
    private fun replace(from: String, copy: String, bytes: ByteArray): Replaced {
        try {
            if (!files.create(copy, bytes)) return Replaced.Occupied
            if (files.read(copy)?.contentEquals(bytes) != true) throw IOException("la copia no quedó igual")
            // Si lo borraron mientras tanto, la copia es la única que hay.
            val now = files.read(from) ?: return Replaced.Done
            if (!now.contentEquals(bytes)) {
                discard(copy, bytes, from)
                return Replaced.Changed
            }
            files.delete(from)
            return Replaced.Done
        } catch (e: IOException) {
            // Pudo fallar después de borrarlo.
            if (quietly { files.read(from) == null && files.read(copy)?.contentEquals(bytes) == true } == true) return Replaced.Done
            discard(copy, bytes, from)
            throw e
        }
    }

    /**
     * Quita la copia que se hizo aquí, entera o a medias, si [from] sigue en su
     * sitio. Si dice otra cosa, es de otro programa y no se toca.
     */
    private fun discard(copy: String, bytes: ByteArray, from: String) {
        quietly {
            val now = files.read(copy)
            val ours = now != null && now.size <= bytes.size && now.contentEquals(bytes.copyOf(now.size))
            if (ours && files.read(from) != null) files.delete(copy)
        }
    }

    /** De la carpeta de paso a la papelera, como [name]. Si algo falla se queda ahí, que también es la papelera. */
    private fun fromPassing(at: String, name: String): String {
        val named = if (nameOf(at) == name) at else quietly { rename(at, name) } ?: return at
        val done = quietly { move(named, FOLDER) } ?: return named
        tidy(folderOf(at))
        return done
    }

    /**
     * Dónde quedó tras moverla a [folder], o `null` si aquí no se puede mover. Si se
     * puede y falla, no se intenta copiando: borrar el original es menos seguro.
     */
    private fun move(path: String, folder: String): String? = try {
        files.move(path, folder)
    } catch (e: IOException) {
        arrived(path, join(folder, nameOf(path))) ?: throw e
    }

    private fun rename(path: String, name: String): String? = try {
        files.rename(path, name)
    } catch (e: IOException) {
        arrived(path, join(folderOf(path), name)) ?: throw e
    }

    /** Pudo fallar después de hacerlo: si ya está en [to], ahí quedó. */
    private fun arrived(from: String, to: String): String? = to.takeIf { files.read(from) == null && files.read(to) != null }

    private fun tidy(folder: String) {
        if (folderOf(folder) == FOLDER) quietly { files.removeEmpty(folder) }
    }

    private fun freeName(name: String): String {
        val taken = files.names(FOLDER)
        return generateSequence(0) { it + 1 }.map { trashName(name, it) }.first { free -> taken.none { same(it, free) } }
    }

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (_: IOException) {
        null
    }

    companion object {
        const val FOLDER = ".trash"

        /** Donde se le cambia el nombre a una nota, dentro de la papelera. Se borra al terminar. */
        internal const val PASSING = "moviendo"
        private const val ATTEMPTS = 3

        /** `nota.md`, `nota 1.md`, `nota 2.md`… como `trash_name` del escritorio. */
        internal fun trashName(name: String, attempt: Int): String {
            if (attempt == 0) return name
            val dot = name.lastIndexOf('.')
            return if (dot > 0) "${name.substring(0, dot)} $attempt${name.substring(dot)}" else "$name $attempt"
        }

        /** El almacenamiento de Android no distingue mayúsculas, y el acento puede ir suelto. */
        private fun same(a: String, b: String) = TagName.nfc(a).equals(TagName.nfc(b), ignoreCase = true)

        private fun nameOf(path: String) = path.substringAfterLast('/')

        private fun folderOf(path: String) = path.substringBeforeLast('/', "")

        private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
    }
}
