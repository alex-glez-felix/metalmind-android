package io.github.alexglezfelix.metalmind.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Las ediciones empezadas, un archivo por nota en [dir]: en la app, nunca en el vault ni en la caché. */
class FileEditJournal(private val dir: File) : EditJournal {
    override fun put(edit: PendingEdit) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("no se pudo crear $dir")
        val file = file(edit.note)
        val tmp = File(dir, file.name + ".tmp")
        FileOutputStream(tmp).use { stream ->
            val out = DataOutputStream(stream.buffered())
            out.writeInt(FORMAT + edit.kind.ordinal)
            for (part in listOf(edit.note.toByteArray(), edit.text.toByteArray(), edit.before, edit.after)) {
                out.writeInt(part.size)
                out.write(part)
            }
            out.flush()
            // En disco antes de tocar la nota: si no, un apagón podría dejarla a medias y sin anotar.
            stream.fd.sync()
        }
        if (!tmp.renameTo(file)) throw IOException("no se pudo guardar $file")
        syncDir()
    }

    override fun get(note: String): PendingEdit? = file(note).takeIf { it.isFile }?.let(::read)

    override fun all(): List<PendingEdit> =
        dir.listFiles().orEmpty().filter { it.name.endsWith(SUFFIX) }.sortedBy { it.name }.mapNotNull(::read)

    override fun remove(note: String) {
        val file = file(note)
        if (!file.delete() && file.exists()) throw IOException("no se pudo borrar $file")
    }

    /** `null` si está roto: se escribe entero o nada, así que no lo dejó la app. */
    private fun read(file: File): PendingEdit? = try {
        val size = file.length()
        DataInputStream(file.inputStream().buffered()).use { input ->
            val kind = PendingEdit.Kind.entries.getOrNull(input.readInt() - FORMAT) ?: return null
            fun part(): ByteArray {
                val length = input.readInt()
                if (length !in 0..size) throw IOException("$file: una parte de $length bytes")
                return ByteArray(length).also(input::readFully)
            }
            PendingEdit(String(part()), String(part()), part(), part(), kind)
        }
    } catch (_: IOException) {
        null
    }

    private fun file(note: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(note.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, name + SUFFIX)
    }

    /** Que el rename también sobreviva a un apagón. No todos los sistemas dejan abrir una carpeta. */
    private fun syncDir() {
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // Sin esto solo se pierde esa garantía; si muere la app y no el teléfono, da igual.
        }
    }

    private companion object {
        /** El de [PendingEdit.Kind.Append]; los demás tipos, los números que siguen. */
        const val FORMAT = 1
        const val SUFFIX = ".edicion"
    }
}
