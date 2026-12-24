package io.github.alexglezfelix.metalmind.core

import java.io.IOException

/** Archivos nuevos en carpetas del vault que no son la de las capturas: páginas de tag y plantillas. */
object NewFile {
    /**
     * Crea `name.md` en [folder] con [content] tal cual. `false` si ya había
     * uno con ese nombre, sin distinguir mayúsculas ni cómo estén escritos los
     * acentos: a diferencia de una captura, no prueba con otro.
     */
    fun create(folder: NoteFolder, name: String, content: String): Boolean {
        val file = TagName.nfc(name) + NoteName.EXTENSION
        if (folder.names().any { TagName.nfc(it).equals(file, ignoreCase = true) }) return false
        return folder.create(file, content)
    }

    /**
     * Si Windows no admite un archivo con este nombre (`con`, `nul`, `com1`…).
     * El tag vale igual, pero su página no llegaría a un equipo con Windows.
     */
    fun reservedInWindows(name: String): Boolean = WINDOWS.matches(name)

    private val WINDOWS = Regex("con|prn|aux|nul|(com|lpt)[1-9]", RegexOption.IGNORE_CASE)

    /** El texto de una plantilla: tal cual, también sus líneas vacías del final, y con un salto que lo cierre. */
    fun template(text: String): String = if (text.endsWith('\n')) text else "$text\n"
}

/**
 * El id de la carpeta [name] dentro de esta; la crea si falta. Si ya hay una
 * con otras mayúsculas (`Tags/`), falla: Android no deja crear otra al lado, y
 * el escritorio no miraría en esa.
 */
fun ChosenFolder.exactFolder(name: String): String {
    fun existing(): ChosenFolder.Child? = children().filter { it.name.equals(name, ignoreCase = true) }.let { named ->
        named.firstOrNull { it.name == name && it.isFolder } ?: named.firstOrNull()
    }
    fun ChosenFolder.Child.checked(): String {
        if (!isFolder) throw IOException("ya hay un archivo llamado ${this.name}, y hace falta una carpeta $name/")
        if (this.name != name) throw IOException("la carpeta se llama ${this.name}/, y Metalmind busca $name/")
        return id
    }
    existing()?.let { return it.checked() }
    val created = createFolder(name)
    if (created.name == name) return created.id
    // Apareció entretanto y el sistema le puso otro nombre a esta, que está vacía.
    delete(created)
    existing()?.let { return it.checked() }
    throw IOException("la carpeta $name/ quedó como ${created.name}/")
}
