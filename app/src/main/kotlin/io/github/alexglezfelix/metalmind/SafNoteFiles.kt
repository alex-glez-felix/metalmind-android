package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import io.github.alexglezfelix.metalmind.core.NoteEditor
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Las notas del vault para [io.github.alexglezfelix.metalmind.core.NoteWriter],
 * por su URI. Es lo único de la app que puede escribir en una nota que ya
 * existe, y todavía nada lo usa: ver docs/edicion.md.
 */
class SafNoteFiles(private val resolver: ContentResolver) : NoteFiles {
    override fun read(note: String): ByteArray? = access {
        val uri = Uri.parse(note)
        val input = ifPresent(uri) { resolver.openInputStream(uri) } ?: return null
        input.use {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (bytes.size() <= NoteEditor.MAX_NOTE_BYTES) {
                val n = it.read(buffer)
                if (n < 0) break
                bytes.write(buffer, 0, n)
            }
            bytes.toByteArray()
        }
    }

    override fun open(note: String): NoteHandle? = access {
        val uri = Uri.parse(note)
        // El modo "rw" crea el archivo si no está. El almacenamiento del teléfono
        // rechaza antes una nota borrada; por si otro proveedor no, se pregunta.
        val flags = flags(uri) ?: return null
        if (flags and Document.FLAG_SUPPORTS_WRITE == 0) throw IOException("$uri es de solo lectura")
        val file = ifPresent(uri) { resolver.openFileDescriptor(uri, "rw") } ?: return null
        try {
            // Un proveedor remoto puede dar un tubo, donde no hay posiciones.
            if (!OsConstants.S_ISREG(Os.fstat(file.fileDescriptor).st_mode)) throw IOException("$uri no es un archivo normal")
        } catch (e: Exception) {
            file.close()
            throw e
        }
        Handle(file)
    }

    /** Lo que abre [open], o `null` si falla porque la nota ya no está. */
    private inline fun <T : Any> ifPresent(uri: Uri, open: () -> T?): T? = try {
        open() ?: throw IOException("no se pudo abrir $uri")
    } catch (e: Exception) {
        if (flags(uri) == null) null else throw e
    }

    /** Las [Document.COLUMN_FLAGS] de la nota, o `null` si no está. */
    private fun flags(uri: Uri): Int? = try {
        query(uri)
    } catch (e: IllegalArgumentException) {
        // Así dice el almacenamiento del teléfono que un archivo de la carpeta
        // no existe. Si la carpeta tampoco responde, no se sabe: no hay acceso.
        val folder = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        if (query(folder) == null) throw e
        null
    }

    private fun query(uri: Uri): Int? =
        resolver.query(uri, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { if (it.moveToFirst()) it.getInt(0) else null }

    private class Handle(private val file: ParcelFileDescriptor) : NoteHandle {
        private val fd = file.fileDescriptor

        override fun read(): ByteArray = access {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (bytes.size() <= NoteEditor.MAX_NOTE_BYTES) {
                val n = Os.pread(fd, buffer, 0, buffer.size, bytes.size().toLong())
                if (n <= 0) break
                bytes.write(buffer, 0, n)
            }
            bytes.toByteArray()
        }

        override fun write(at: Int, bytes: ByteArray) = access {
            var done = 0
            while (done < bytes.size) done += Os.pwrite(fd, bytes, done, bytes.size - done, (at + done).toLong())
        }

        override fun truncate(size: Int) = access { Os.ftruncate(fd, size.toLong()) }

        override fun sync() = access { Os.fsync(fd) }

        override fun close() = file.close()
    }
}

/** Todo lo que falle, como [IOException]: el sistema da [ErrnoException] y el proveedor, lo que sea. */
private inline fun <T> access(block: () -> T): T = try {
    block()
} catch (e: ErrnoException) {
    throw IOException(e.message, e)
} catch (e: RuntimeException) {
    throw IOException(e.message ?: e.javaClass.simpleName, e)
}
