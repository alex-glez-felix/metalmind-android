package io.github.alexglezfelix.metalmind.core

/**
 * Una carpeta con notas. [path] es su ruta en el vault (`proyectos/rust`),
 * vacía en la raíz, y [notes] cuenta las suyas y las de sus subcarpetas, que
 * son las que se ven al tocarla.
 */
data class Folder(val path: String, val notes: Int, val folders: List<Folder>) {
    val name: String get() = path.substringAfterLast('/')
}

/** Una carpeta como fila del árbol; [open] es `null` si no tiene subcarpetas que abrir. */
data class FolderRow(val folder: Folder, val depth: Int, val open: Boolean?)

/**
 * El árbol de carpetas del vault. Sale de las rutas de las notas, así que una
 * carpeta sin ninguna (`recordings/`, `adjuntos/`) no aparece.
 */
object FolderTree {
    /** La raíz, con las carpetas por nombre sin distinguir mayúsculas ni acentos. */
    fun of(notePaths: Iterable<String>): Folder {
        val root = Building("")
        for (path in notePaths) {
            var folder = root
            folder.notes++
            for (name in path.split('/').dropLast(1)) {
                val parent = folder
                folder = parent.folders.getOrPut(name) {
                    Building(if (parent.path.isEmpty()) name else "${parent.path}/$name")
                }
                folder.notes++
            }
        }
        return root.build()
    }

    /** Las filas que se ven bajo [root] (sin ella) con las carpetas de [open] abiertas. */
    fun rows(root: Folder, open: Set<String>): List<FolderRow> = buildList { addRows(root, 0, open) }

    private fun MutableList<FolderRow>.addRows(parent: Folder, depth: Int, open: Set<String>) {
        for (folder in parent.folders) {
            val isOpen = if (folder.folders.isEmpty()) null else folder.path in open
            add(FolderRow(folder, depth, isOpen))
            if (isOpen == true) addRows(folder, depth + 1, open)
        }
    }

    private class Building(val path: String) {
        var notes = 0
        val folders = HashMap<String, Building>()

        fun build(): Folder = Folder(
            path,
            notes,
            folders.values.map { it.build() }.sortedWith(compareBy({ NoteSearch.fold(it.name) }, { it.name })),
        )
    }
}
