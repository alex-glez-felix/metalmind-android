package io.github.alexglezfelix.metalmind.core

import java.time.ZonedDateTime

/**
 * La nota del día, como `daily` en la configuración del escritorio
 * (docs/config.md): esa no se sincroniza, así que aquí se repite con los mismos
 * valores de fábrica.
 */
data class DailyNote(
    /** Dentro del vault; vacía es la raíz. */
    val folder: String = "diario",
    /** Un formato de [DateFormat]; un `/` hace subcarpetas. */
    val format: String = "YYYY-MM-DD",
    /** La plantilla con la que nace; sin ella, vacía. */
    val template: String? = null,
) {
    /**
     * La ruta sin `.md` de la nota del día de [now], en su zona horaria, o
     * `null` si no da una ruta del vault que el teléfono pueda guardar.
     */
    fun path(now: ZonedDateTime): String? {
        val name = DateFormat.parse(format)?.format(now) ?: return null
        // Solo se quita un `/` final, como el escritorio: `/` sigue siendo inválida.
        val path = if (folder.isEmpty()) name else folder.removeSuffix("/") + "/" + name
        val valid = path.split('/').all { part ->
            part.isNotBlank() && !part.startsWith('.') &&
                part.none { it in NoteTitle.FORBIDDEN || it.isISOControl() } && part.toByteArray().size <= MAX_BYTES
        }
        return path.takeIf { valid }
    }

    companion object {
        private const val MAX_BYTES = 240

        /** Lo que llena `{{title}}` y el nombre del archivo: lo último de la ruta. */
        fun title(path: String): String = path.substringAfterLast('/')

        fun folder(path: String): String = path.substringBeforeLast('/', "")

        /** El id de la nota [path] (sin `.md`) si ya existe. En el nombre no distingue mayúsculas, como el almacenamiento de Android. */
        fun find(index: VaultIndex, path: String): String? {
            val wanted = TagName.nfc(path + NoteName.EXTENSION)
            val same = index.notes(NoteSource.InFolder(folder(path))).filter { TagName.nfc(it.path).equals(wanted, ignoreCase = true) }
            return (same.firstOrNull { it.path == wanted } ?: same.firstOrNull())?.id
        }
    }
}
