package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/** La carpeta del vault que se eligió, para encontrar en ella la de las grabaciones. */
interface ChosenFolder {
    data class Child(val id: String, val name: String, val isFolder: Boolean)

    fun children(): List<Child>

    /** Crea una carpeta. Si el nombre ya estaba, el sistema puede ponerle otro: `recordings (1)`. */
    fun createFolder(name: String): Child

    fun delete(child: Child)
}

/**
 * El id de `recordings/` en [chosen]; la crea si falta. Vale con otras
 * mayúsculas (`Recordings/`): el almacenamiento de Android no las distingue, y
 * crear otra al lado repartiría los audios en dos carpetas.
 */
fun AudioRecordings.folderIn(chosen: ChosenFolder): String {
    existing(chosen)?.let { return it.id }
    val created = chosen.createFolder(FOLDER)
    if (created.name.equals(FOLDER, ignoreCase = true)) return created.id
    // Con otro nombre no es la carpeta que se busca: la próxima vez tampoco se
    // encontraría, y se crearía otra más. Está vacía, recién creada.
    chosen.delete(created)
    // Pudo aparecer entretanto (Syncthing, por ejemplo).
    existing(chosen)?.let { return it.id }
    throw IOException("la carpeta elegida guardó $FOLDER/ como ${created.name}/")
}

private fun existing(chosen: ChosenFolder): ChosenFolder.Child? {
    val named = chosen.children().filter { it.name.equals(AudioRecordings.FOLDER, ignoreCase = true) }
    // Si el almacenamiento sí distingue mayúsculas puede haber varias: siempre la misma.
    val folders = named.filter { it.isFolder }.sortedBy { it.name }
    folders.firstOrNull { it.name == AudioRecordings.FOLDER }?.let { return it }
    folders.firstOrNull()?.let { return it }
    if (named.isEmpty()) return null
    throw IOException("en la carpeta elegida hay un archivo llamado ${named.first().name}, y los audios van en una carpeta con ese nombre")
}
