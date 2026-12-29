package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.alexglezfelix.metalmind.core.ChosenFolder
import io.github.alexglezfelix.metalmind.core.TrashFiles
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Los archivos de la carpeta elegida para [io.github.alexglezfelix.metalmind.core.NoteTrash],
 * por su ruta: cada nombre se busca en su carpeta, porque el id de un documento es
 * cosa del proveedor. Una por operación: recuerda las carpetas que encuentra.
 */
class SafTrashFiles(private val resolver: ContentResolver, private val tree: Uri) : TrashFiles {
    private val root = SafNoteFolder(resolver, tree)
    private val folders = hashMapOf("" to root)

    override fun read(path: String): ByteArray? = access {
        val uri = find(path) ?: return null
        val input = resolver.openInputStream(uri) ?: throw IOException("no se pudo abrir $path")
        input.use {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                bytes.write(buffer, 0, n)
                if (bytes.size() > MAX_BYTES) throw IOException("el archivo es demasiado grande")
            }
            bytes.toByteArray()
        }
    }

    override fun names(folder: String): List<String> = access { folder(folder)?.children().orEmpty().map { it.name } }

    override fun ensureFolder(folder: String) {
        access { if (folder(folder) == null) folders[folder] = root.subfolder(folder) }
    }

    override fun newFolder(inside: String, name: String): String = access {
        val created = existing(inside).createFolder(name)
        join(inside, created.name).also { folders[it] = SafNoteFolder(resolver, tree, created.id) }
    }

    override fun move(path: String, folder: String): String? = access {
        val uri = existingFile(path)
        if (!supports(uri, Document.FLAG_SUPPORTS_MOVE)) return null
        val target = existing(folder)
        val moved = DocumentsContract.moveDocument(resolver, uri, existing(folderOf(path)).folder, target.folder)
            ?: throw IOException("no se pudo mover $path")
        join(folder, target.displayName(moved) ?: throw IOException("$path no está donde se movió"))
    }

    override fun rename(path: String, name: String): String? = access {
        val uri = existingFile(path)
        if (!supports(uri, Document.FLAG_SUPPORTS_RENAME)) return null
        val renamed = DocumentsContract.renameDocument(resolver, uri, name) ?: throw IOException("no se pudo renombrar $path")
        join(folderOf(path), root.displayName(renamed) ?: throw IOException("$path no está donde se renombró"))
    }

    override fun create(path: String, bytes: ByteArray): Boolean =
        access { existing(folderOf(path)).createSynced(path.substringAfterLast('/'), bytes) }

    override fun delete(path: String) = access {
        if (!DocumentsContract.deleteDocument(resolver, existingFile(path))) throw IOException("no se pudo borrar $path")
    }

    override fun removeEmpty(folder: String) = access {
        val empty = folder(folder) ?: return
        // Borrar una carpeta se lleva lo que tenga dentro.
        if (empty.children().isEmpty()) DocumentsContract.deleteDocument(resolver, empty.folder)
        folders -= folder
    }

    private fun folder(path: String): SafNoteFolder? = folders[path] ?: child(path) { it.isFolder }
        ?.let { SafNoteFolder(resolver, tree, it.id) }?.also { folders[path] = it }

    private fun existing(folder: String) = folder(folder) ?: throw IOException("no está la carpeta $folder/")

    private fun find(path: String): Uri? =
        child(path) { !it.isFolder }?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it.id) }

    private fun existingFile(path: String) = find(path) ?: throw IOException("$path ya no está")

    private fun child(path: String, matches: (ChosenFolder.Child) -> Boolean): ChosenFolder.Child? =
        folder(folderOf(path))?.children()?.firstOrNull { it.name == path.substringAfterLast('/') && matches(it) }

    private fun supports(uri: Uri, flag: Int): Boolean =
        resolver.query(uri, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { it.moveToFirst() && it.getInt(0) and flag != 0 }
            ?: throw IOException("no se pudo leer $uri")

    private fun folderOf(path: String) = path.substringBeforeLast('/', "")

    private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"

    private companion object {
        /** Se lee entera a la memoria. Mucho más que cualquier nota: el índice solo lee hasta 4 MB. */
        const val MAX_BYTES = 32 * 1024 * 1024
    }
}
