package io.github.alexglezfelix.metalmind.core

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** `recordings/` en el vault. */
interface RecordingsFolder {
    fun names(): List<String>

    /**
     * Crea [name] con lo que hay en [audio] sin pisar nada: si el nombre ya
     * estaba, devuelve `false` y no toca nada.
     */
    fun create(name: String, audio: File): Boolean

    fun read(name: String): InputStream

    /** Borra [name]; solo se le pide para una copia a medias de esta misma app. */
    fun delete(name: String)
}

/**
 * Las grabaciones que este proceso tiene entre manos. Una sola por proceso:
 * lo que hay en disco y no está aquí lo dejó un proceso que ya murió.
 */
class OpenRecordings {
    private val stems = HashSet<String>()

    /** Grabaciones que no cupieron en el disco: aquí están enteras mientras viva el proceso. */
    private val unsaved = HashMap<String, ShortArray>()

    /** Se escribe en el vault de una en una. */
    internal val moving = Any()

    @Synchronized
    internal fun claim(stem: String): Boolean = stems.add(stem)

    @Synchronized
    internal fun release(stem: String) {
        stems -= stem
    }

    @Synchronized
    internal fun remember(stem: String, samples: ShortArray) {
        unsaved[stem] = samples
    }

    @Synchronized
    internal fun forget(stem: String) {
        unsaved -= stem
    }

    @Synchronized
    internal fun remembered(stem: String): ShortArray? = unsaved[stem]

    @Synchronized
    internal fun remembered(): Set<String> = unsaved.keys.toSet()

    /** Aparta un nombre para [at] que no use nadie, ni aquí ni en [files]; [own] cuenta como libre. */
    @Synchronized
    internal fun reserve(at: LocalDateTime, files: List<String>, own: String? = null): String {
        val taken = files.map { it.substringBefore('.') } + stems + unsaved.keys
        val stem = AudioRecordings.fileName(at, taken.filter { it != own }.map { it + AudioRecordings.EXTENSION })
            .removeSuffix(AudioRecordings.EXTENSION)
        stems += stem
        return stem
    }
}

/** Lo que hizo [LocalRecordings.rescue]. */
data class Rescue(
    /** Los audios, ya en `recordings/`, de grabaciones que se cortaron porque murió el proceso. */
    val cut: List<String> = emptyList(),
    /** Cuántos más esperaban en la app y ya pasaron. */
    val waiting: Int = 0,
    /** Por qué alguno sigue en la app. */
    val error: Exception? = null,
)

/**
 * Las grabaciones mientras están en la app, en [dir] (almacenamiento privado),
 * hasta que quedan en [folder]. Todos los archivos de una llevan el mismo nombre:
 *
 * - `.grabando`: lo grabado hasta ahora, en PCM de 16 bits. Se escribe
 *   mientras se graba, así que sobrevive al proceso.
 * - `.pcm`: lo mismo, ya detenida; el nombre pasa a ser la hora en que se detuvo.
 * - `.m4a.part`: a medio codificar.
 * - `.m4a`: el audio entero, que es lo que se copia al vault.
 *
 * Nada de esto se borra hasta comprobar que el audio quedó entero en el vault,
 * salvo que se descarte. Morir en cualquier punto deja algo de lo que [rescue]
 * puede seguir, sin perder el audio ni repetirlo.
 */
class LocalRecordings(
    private val dir: File,
    private val open: OpenRecordings,
    /** La carpeta de las grabaciones, o `null` si aún no se eligió vault. */
    private val folder: () -> RecordingsFolder?,
    /** Codifica a m4a; si el archivo no quedó entero, lanza una excepción. */
    private val encode: (ShortArray, File) -> Unit,
    /** Donde esperaban los audios en versiones anteriores. */
    private val legacyDir: File? = null,
    private val freeBytes: () -> Long = { dir.usableSpace },
    private val now: () -> LocalDateTime = LocalDateTime::now,
) : AudioSink {
    override fun start(): AudioSink.Recording {
        dir.mkdirs()
        return Recording(open.reserve(now(), files()))
    }

    private inner class Recording(private val stem: String) : AudioSink.Recording {
        private val copy = File(dir, stem + RECORDING)

        /** `null` si no se pudo crear, o si ya se dejó de escribir. */
        private var out: RandomAccessFile? = try {
            RandomAccessFile(copy, "rw")
        } catch (_: IOException) {
            null
        }

        override fun append(samples: ShortArray, count: Int): Boolean {
            val out = out ?: return false
            try {
                // El m4a también necesita espacio, y vale más que esta copia.
                if (freeBytes() < RESERVE + count * 2) throw IOException("casi no hay espacio")
                writePcm(out, samples, 0, count)
            } catch (_: IOException) {
                // Lo escrito hasta aquí se queda; seguir después dejaría un hueco.
                close()
                return false
            }
            return true
        }

        override fun save(samples: ShortArray): String {
            val whole = out != null
            close()
            val stem = stop(stem, now())
            try {
                try {
                    encodeTo(samples, stem)
                } catch (e: Exception) {
                    if (whole || complete(stem, samples)) throw IOException("${reason(e)}. $KEPT", e)
                    open.remember(stem, samples)
                    throw IOException(NO_ROOM, e)
                }
                try {
                    return move(stem)
                } catch (e: Exception) {
                    // SecurityException si se perdió el permiso, o lo que relance el proveedor.
                    throw IOException("${reason(e)}. $KEPT", e)
                }
            } finally {
                open.release(stem)
            }
        }

        override fun discard() {
            close()
            copy.delete()
            open.release(stem)
        }

        override fun keep(): Boolean {
            close()
            val some = copy.length() > 1
            if (!some) copy.delete()
            open.release(stem)
            return some
        }

        private fun close() {
            try {
                out?.close()
            } catch (_: IOException) {
                // Lo que se alcanzó a escribir ya está en el archivo.
            }
            out = null
        }
    }

    /**
     * Pasa a `recordings/` lo que se quedó en la app: las grabaciones que cortó
     * la muerte del proceso y los audios que no se pudieron copiar. No toca lo
     * que este proceso está grabando o guardando. Si algo falla con una, sigue
     * con las demás.
     */
    fun rescue(): Rescue {
        adoptLegacy()
        deleteAbandoned()
        if (folder() == null) return Rescue()
        val onDisk = files().filter { name -> KINDS.any { name.endsWith(it) } }.map { it.substringBefore('.') }
        val stems = (onDisk + open.remembered()).distinct().sorted()
        val cut = mutableListOf<String>()
        var waiting = 0
        var error: Exception? = null
        for (found in stems) {
            if (!open.claim(found)) continue
            var stem = found
            try {
                val recording = File(dir, stem + RECORDING)
                val wasCut = recording.exists() && !audio(stem).exists()
                // Se cortó cuando se escribió lo último.
                if (wasCut) stem = stop(stem, time(recording.lastModified()))
                if (!audio(stem).exists()) {
                    // Sin copia: otro rescate la terminó antes de que esta la apartara.
                    val samples = open.remembered(stem) ?: readPcm(copyOf(stem) ?: continue)
                    if (samples.isEmpty()) {
                        delete(stem)
                        continue
                    }
                    encodeTo(samples, stem)
                }
                val name = move(stem)
                if (wasCut) cut += name else waiting++
            } catch (e: Exception) {
                if (error == null) error = e
            } finally {
                open.release(stem)
            }
        }
        return Rescue(cut, waiting, error)
    }

    /** Marca [stem] como detenida en [at] y devuelve su nombre desde ahora, también apartado. */
    private fun stop(stem: String, at: LocalDateTime): String {
        val stopped = open.reserve(at, files(), own = stem)
        val recording = File(dir, stem + RECORDING)
        if (recording.exists() && !recording.renameTo(File(dir, stopped + STOPPED))) {
            if (stopped != stem) open.release(stopped)
            return stem
        }
        if (stopped != stem) open.release(stem)
        return stopped
    }

    /**
     * Le añade a la copia de [stem] lo que le falta de [samples]. `false` si no
     * cupo; lo que ya estaba escrito no se toca, porque con el disco lleno el
     * sitio que se suelta puede no volver.
     */
    private fun complete(stem: String, samples: ShortArray): Boolean = try {
        val copy = copyOf(stem) ?: File(dir, stem + STOPPED)
        RandomAccessFile(copy, "rw").use { file ->
            // Desde la última muestra entera.
            val done = (file.length() / 2).toInt()
            file.seek(done * 2L)
            writePcm(file, samples, done)
        }
        true
    } catch (_: IOException) {
        false
    }

    private fun encodeTo(samples: ShortArray, stem: String) {
        val partial = File(dir, stem + AudioRecordings.EXTENSION + AudioRecordings.PARTIAL_SUFFIX)
        try {
            // Con el disco lleno pudo no crearse al empezar a grabar.
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("no se puede escribir en la app: no queda espacio")
            encode(samples, partial)
            if (!partial.renameTo(audio(stem))) throw IOException("no se pudo terminar ${audio(stem).name}")
        } catch (e: Exception) {
            partial.delete()
            throw e
        }
    }

    /** Copia el audio de [stem] al vault, borra lo que había en la app y devuelve con qué nombre quedó. */
    private fun move(stem: String): String = synchronized(open.moving) {
        val target = folder() ?: throw IOException("no hay carpeta elegida")
        val name = put(target, audio(stem))
        delete(stem)
        name
    }

    private fun put(target: RecordingsFolder, audio: File): String {
        val taken = target.names().associateBy { it.lowercase() }
        for (name in AudioRecordings.candidates(audio.name).take(MAX_TRIES)) {
            val there = taken[name.lowercase()]
            if (there != null) {
                when (compare(target, there, audio)) {
                    // El proceso murió después de copiarlo y antes de borrarlo de la app.
                    Match.Same -> return there
                    // Murió copiándolo: ese pedazo es nuestro.
                    Match.Beginning -> target.delete(there)
                    Match.Other, Match.Unreadable -> continue
                }
            }
            if (!target.create(name, audio)) continue
            // De esto depende borrar el de la app: que esté entero, leído del
            // vault. Si no deja leerlo, vale que al escribirlo no dio error.
            val written = compare(target, name, audio)
            if (written != Match.Same && written != Match.Unreadable) {
                target.delete(name)
                throw IOException("$name no quedó entero en ${AudioRecordings.FOLDER}/")
            }
            return name
        }
        throw IOException("no se encontró un nombre libre para ${audio.name}")
    }

    private enum class Match { Same, Beginning, Other, Unreadable }

    /** Si lo que hay en el vault como [name] es [audio], solo su principio, u otra cosa. */
    private fun compare(target: RecordingsFolder, name: String, audio: File): Match = try {
        target.read(name).buffered().use { there ->
            audio.inputStream().buffered().use { ours ->
                var a: Int
                var b: Int
                do {
                    a = there.read()
                    b = ours.read()
                } while (a == b && a >= 0)
                when {
                    a == b -> Match.Same
                    a < 0 -> Match.Beginning
                    else -> Match.Other
                }
            }
        }
    } catch (_: IOException) {
        Match.Unreadable
    }

    /** Primero la copia y al final el m4a: si se corta en medio, el m4a sigue diciendo con qué nombre quedó. */
    private fun delete(stem: String) {
        for (kind in KINDS) File(dir, stem + kind).delete()
        open.forget(stem)
    }

    private fun adoptLegacy() {
        val old = legacyDir?.listFiles().orEmpty().filter { it.isFile && AudioRecordings.isAudio(it.name) }
        if (old.isEmpty()) return
        dir.mkdirs()
        for (file in old) file.renameTo(File(dir, AudioRecordings.nextFree(file.name, files())))
    }

    /**
     * Lo que dejó un proceso que murió codificando: no se puede abrir. Solo los
     * viejos: uno reciente puede ser de una captura que aún está guardando.
     */
    private fun deleteAbandoned() {
        val limit = System.currentTimeMillis() - ABANDONED_AFTER_MILLIS
        dir.listFiles().orEmpty()
            .filter { it.name.endsWith(AudioRecordings.PARTIAL_SUFFIX) && it.lastModified() < limit }
            .forEach { it.delete() }
    }

    private fun files(): List<String> = dir.list().orEmpty().toList()

    private fun audio(stem: String) = File(dir, stem + AudioRecordings.EXTENSION)

    private fun copyOf(stem: String): File? = listOf(STOPPED, RECORDING).map { File(dir, stem + it) }.firstOrNull { it.exists() }

    private fun time(millis: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

    private fun reason(e: Exception) = e.message ?: e.javaClass.simpleName

    companion object {
        private const val RECORDING = ".grabando"
        private const val STOPPED = ".pcm"

        /** En el orden en que se borran. */
        private val KINDS = listOf(RECORDING, STOPPED, AudioRecordings.EXTENSION)

        /**
         * Lo que la copia deja libre. El m4a de diez minutos son 2.4 MB, y pasa
         * dos veces por el disco (app y vault); el resto es porque
         * el espacio libre cuenta también lo que Android aparta para el sistema:
         * en un emulador, con 120 MB libres una app ya no podía escribir nada.
         */
        const val RESERVE = 200L * 1024 * 1024

        private const val MAX_TRIES = 100
        private const val ABANDONED_AFTER_MILLIS = 60 * 60 * 1000L
        private const val KEPT = "El audio quedó en la app y pasará a ${AudioRecordings.FOLDER}/ al volver a abrirla"

        private const val NO_ROOM =
            "No cabe en el teléfono: libera espacio y vuelve a la app sin cerrarla, o se perderá lo que falta"

        private const val CHUNK = 64 * 1024

        /** Escribe en [out] las muestras de [from] a [to] (sin incluir). */
        private fun writePcm(out: RandomAccessFile, samples: ShortArray, from: Int, to: Int = samples.size) {
            val bytes = ByteBuffer.allocate((to - from).coerceIn(0, CHUNK / 2) * 2).order(ByteOrder.LITTLE_ENDIAN)
            var at = from
            while (at < to) {
                val n = minOf(bytes.capacity() / 2, to - at)
                bytes.clear()
                bytes.asShortBuffer().put(samples, at, n)
                out.write(bytes.array(), 0, n * 2)
                at += n
            }
        }

        /** Las muestras de [file]; la última, si se cortó a la mitad, no cuenta. */
        private fun readPcm(file: File): ShortArray {
            val samples = ShortArray((file.length() / 2).toInt())
            val chunk = ByteArray(CHUNK)
            var at = 0
            DataInputStream(file.inputStream()).use { input ->
                while (at < samples.size) {
                    val n = minOf(chunk.size, (samples.size - at) * 2)
                    input.readFully(chunk, 0, n)
                    ByteBuffer.wrap(chunk, 0, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples, at, n / 2)
                    at += n / 2
                }
            }
            return samples
        }
    }
}
