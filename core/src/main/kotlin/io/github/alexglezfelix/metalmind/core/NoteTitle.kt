package io.github.alexglezfelix.metalmind.core

/** El nombre que se escribe para una nota nueva: el de su archivo y lo que llena `{{title}}`. */
object NoteTitle {
    enum class Problem {
        /** Todavía no hay nada escrito. */
        Empty,

        /** Con un punto delante, el vault no la vería. */
        Hidden,

        /** Lleva algo que falla en Android, Windows o al sincronizar; o `/`, que sería una carpeta. */
        Characters,

        TooLong,

        /** Ya hay una nota con ese nombre en la carpeta donde va. */
        Taken,
    }

    /** Los que no admite el almacenamiento compartido de Android. */
    const val FORBIDDEN = "/\\:*?\"<>|"

    /** Con `-999.md` detrás, cabe en los 255 de ext4. */
    private const val MAX_BYTES = 240

    /** Sin los espacios de los lados ni el `.md`, que también se puede escribir. */
    fun clean(name: String): String {
        val trimmed = name.trim()
        val stem = if (trimmed.endsWith(NoteName.EXTENSION, ignoreCase = true)) trimmed.dropLast(NoteName.EXTENSION.length) else trimmed
        return stem.trimEnd()
    }

    /** Qué tiene de malo [name], ya pasado por [clean], para una nota en [folder] (vacía, la raíz); `null` si vale. */
    fun problem(name: String, index: VaultIndex, folder: String = ""): Problem? = when {
        name.isEmpty() -> Problem.Empty
        name.startsWith('.') -> Problem.Hidden
        name.any { it in FORBIDDEN || it.isISOControl() } -> Problem.Characters
        name.toByteArray().size > MAX_BYTES -> Problem.TooLong
        index.hasNote((if (folder.isEmpty()) "" else "$folder/") + name + NoteName.EXTENSION) -> Problem.Taken
        else -> null
    }

    /** Sin distinguir mayúsculas, como el almacenamiento de Android. */
    private fun VaultIndex.hasNote(path: String): Boolean {
        val wanted = TagName.nfc(path)
        return notes(NoteSource.InFolder("")).any { TagName.nfc(it.path).equals(wanted, ignoreCase = true) }
    }
}
