package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import io.github.alexglezfelix.metalmind.core.ChosenFolder
import io.github.alexglezfelix.metalmind.core.NoteFolder
import io.github.alexglezfelix.metalmind.core.exactFolder
import java.io.IOException

/**
 * La carpeta del vault que el usuario eligió con el selector del sistema
 * (Storage Access Framework). Solo lista nombres y crea archivos nuevos: nunca
 * abre ni reescribe uno que ya existía.
 */
class SafNoteFolder(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val folderId: String = DocumentsContract.getTreeDocumentId(tree),
) : NoteFolder, ChosenFolder {
    internal val folder: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)

    /** Una carpeta dentro de esta (`plantillas`, `meta/tags`); crea las que falten. */
    fun subfolder(path: String): SafNoteFolder =
        path.split('/').fold(this) { inside, name -> SafNoteFolder(resolver, tree, inside.exactFolder(name)) }

    override fun children(): List<ChosenFolder.Child> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), columns, null, null, null)
            ?: throw IOException("no se pudo listar la carpeta")
        return cursor.use {
            buildList(it.count) {
                while (it.moveToNext()) {
                    add(ChosenFolder.Child(it.getString(0), it.getString(1) ?: continue, it.getString(2) == Document.MIME_TYPE_DIR))
                }
            }
        }
    }

    override fun createFolder(name: String): ChosenFolder.Child {
        val uri = DocumentsContract.createDocument(resolver, folder, Document.MIME_TYPE_DIR, name)
            ?: throw IOException("no se pudo crear $name/")
        return ChosenFolder.Child(DocumentsContract.getDocumentId(uri), displayName(uri) ?: name, isFolder = true)
    }

    override fun delete(child: ChosenFolder.Child) {
        DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, child.id))
    }

    override fun names(): List<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("no se pudo listar la carpeta")
        return cursor.use {
            buildList(it.count) { while (it.moveToNext()) add(it.getString(0)) }
        }
    }

    override fun create(name: String, content: String): Boolean = create(name) { uri ->
        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("no se pudo abrir $name")
        out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
    }

    /** Lo mismo, y baja a disco lo escrito: para una copia tras la que se borra el original. */
    fun createSynced(name: String, bytes: ByteArray): Boolean = create(name) { uri ->
        val file = resolver.openFileDescriptor(uri, "wt") ?: throw IOException("no se pudo abrir $name")
        ParcelFileDescriptor.AutoCloseOutputStream(file).use {
            it.write(bytes)
            // Un proveedor remoto puede dar un tubo, que no se puede bajar a disco.
            if (OsConstants.S_ISREG(Os.fstat(it.fd).st_mode)) Os.fsync(it.fd)
        }
    }

    private inline fun create(name: String, write: (Uri) -> Unit): Boolean {
        val uri = DocumentsContract.createDocument(resolver, folder, MIME_TYPE, name)
            ?: throw IOException("no se pudo crear $name")
        val created = displayName(uri)
        if (created != name) {
            // El proveedor no pisa: si el nombre ya estaba, lo cambia (`idea (1).md`).
            // Ese archivo no es el nuestro, así que se borra y se prueba el siguiente.
            DocumentsContract.deleteDocument(resolver, uri)
            if (names().none { it.equals(name, ignoreCase = true) }) {
                throw IOException("la carpeta guardó $name como $created")
            }
            return false
        }
        try {
            write(uri)
        } catch (e: Exception) {
            // Nada a medias: sin contenido, el archivo vacío tampoco se queda.
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return true
    }

    internal fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    companion object {
        /**
         * El tipo que el proveedor asocia a `.md`: con otro, le agregaría su propia
         * extensión al nombre (`idea.md.txt`).
         */
        private val MIME_TYPE: String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension("md") ?: "application/octet-stream"

        /** Un nombre corto para la carpeta: `primary:Notas/Buzón` → `Notas/Buzón`. */
        fun label(tree: Uri): String {
            val id = DocumentsContract.getTreeDocumentId(tree)
            return id.substringAfter(':').ifEmpty { id }
        }
    }
}
