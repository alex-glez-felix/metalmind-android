package io.github.alexglezfelix.metalmind.core

/**
 * Las notas y las imágenes de la carpeta elegida y sus subcarpetas, sin nada
 * oculto: ni la papelera (`.trash`), ni `.git`, ni `.stversions`. De aquí sale todo
 * lo que la app enseña del vault.
 */
class VaultListing private constructor(val notes: List<NoteFile>, val images: List<NoteFile>) {
    /** Algo de una carpeta, como lo lista el sistema. */
    class Item(val id: String, val name: String, val isFolder: Boolean, val modified: Long, val size: Long)

    companion object {
        /** Recorre desde la carpeta de id [root]; [children] lista una por su id. */
        fun of(root: String, children: (folder: String) -> List<Item>): VaultListing {
            val notes = ArrayList<NoteFile>()
            val images = ArrayList<NoteFile>()
            // Cada carpeta pendiente con su ruta dentro de la elegida (`proyectos/`).
            val pending = ArrayDeque(listOf(root to ""))
            while (pending.isNotEmpty()) {
                val (folder, prefix) = pending.removeFirst()
                for (item in children(folder)) {
                    val path = prefix + item.name
                    when {
                        item.name.startsWith('.') -> Unit
                        item.isFolder -> pending += item.id to "$path/"
                        item.name.endsWith(NoteName.EXTENSION, ignoreCase = true) -> notes += NoteFile(item.id, item.modified, item.size, path)
                        VaultFiles.isImage(item.name) -> images += NoteFile(item.id, item.modified, item.size, path)
                    }
                }
            }
            return VaultListing(notes, images)
        }
    }
}
