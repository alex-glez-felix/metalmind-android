package io.github.alexglezfelix.metalmind.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.random.Random

/** Lo que se está editando y todavía no está en la nota. */
class NoteDraft(
    val note: String,
    /** La nota como se abrió. */
    val base: ByteArray,
    val text: String,
    val cursor: Int,
    /** Se deshizo una mezcla: que la próxima vez pregunte en vez de juntar. */
    val ask: Boolean = false,
    /** Cuál se leyó o se guardó por última vez, o la de quien lo escribe si ninguno. Así nadie escribe encima de algo que no vio. La pone [NoteEditing]. */
    val version: Long = 0,
) {
    fun with(version: Long) = NoteDraft(note, base, text, cursor, ask, version)

    /**
     * Esto mismo cuando [saved], lo que decía antes, ya está en la nota: lo que
     * falta es lo que cambió desde entonces.
     */
    fun after(saved: String) = NoteDraft(note, saved.toByteArray(), text, cursor, version = version)

    companion object {
        /** Una versión que nadie más tiene. */
        fun newVersion(): Long = Random.nextLong()
    }
}

/** Los borradores del editor, uno por nota. Solo los cambia [NoteEditing]. */
interface NoteDrafts {
    fun load(note: String): NoteDraft?
    fun save(draft: NoteDraft)
    fun remove(note: String)

    /** Las notas que tienen uno. */
    fun notes(): Set<String>
}

/** Un archivo por borrador en [dir]: en la app, nunca en el vault ni en la caché. */
class FileNoteDrafts(private val dir: File) : NoteDrafts {
    @Synchronized
    override fun load(note: String): NoteDraft? = read(file(note)) { format, name, size ->
        fun part() = ByteArray(readInt().also { if (it !in 0..size) throw IOException("una parte de $it bytes") }).also(::readFully)
        val cursor = readInt()
        val ask = readBoolean()
        val version = readLong()
        val base = part()
        val text = part().let { if (format == UTF8) String(it) else ByteBuffer.wrap(it).asCharBuffer().toString() }
        NoteDraft(name, base, text, cursor, ask, version)
    }

    @Synchronized
    override fun save(draft: NoteDraft) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("no se pudo crear $dir")
        val file = file(draft.note)
        val tmp = File(dir, file.name + ".tmp")
        // Sin fsync, que con cada pausa al escribir sería mucho: lo escrito
        // sobrevive a que muera la app, y a un apagón casi siempre.
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(FORMAT)
            out.writeUTF(draft.note)
            out.writeInt(draft.cursor)
            out.writeBoolean(draft.ask)
            out.writeLong(draft.version)
            // El texto, en sus propios caracteres: en UTF-8 medio emoji no se puede escribir.
            val text = ByteBuffer.allocate(draft.text.length * 2).apply { asCharBuffer().put(draft.text) }.array()
            for (part in listOf(draft.base, text)) {
                out.writeInt(part.size)
                out.write(part)
            }
        }
        if (!tmp.renameTo(file)) throw IOException("no se pudo guardar $file")
    }

    @Synchronized
    override fun remove(note: String) {
        val file = file(note)
        if (!file.delete() && file.exists()) throw IOException("no se pudo borrar $file")
    }

    @Synchronized
    override fun notes(): Set<String> =
        dir.listFiles().orEmpty().filter { it.name.endsWith(SUFFIX) }.mapNotNullTo(LinkedHashSet()) { file -> read(file) { _, name, _ -> name } }

    /** `null` si no hay o está roto: se escribe entero o nada, así que no lo dejó la app. */
    private fun <T> read(file: File, body: DataInputStream.(format: Int, note: String, size: Long) -> T): T? = try {
        if (!file.isFile) null else DataInputStream(file.inputStream().buffered()).use { input ->
            val format = input.readInt()
            if (format !in UTF8..FORMAT) null else input.body(format, input.readUTF(), file.length())
        }
    } catch (_: IOException) {
        null
    }

    private fun file(note: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(note.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, name + SUFFIX)
    }

    private companion object {
        /** El de antes, con el texto en UTF-8: puede quedar alguno. */
        const val UTF8 = 2
        const val FORMAT = 3
        const val SUFFIX = ".borrador"
    }
}
