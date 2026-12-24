package io.github.alexglezfelix.metalmind

import android.content.Context
import io.github.alexglezfelix.metalmind.core.Writing

/**
 * Lo escrito en la captura y todavía sin guardar, en la app. Desde que la
 * captura se abre encima de Inicio, Atrás la cierra: sin esto se perdería. Lo
 * que no es una captura cualquiera ([of]) va aparte.
 */
class CaptureDraft(context: Context, of: Kind = Kind.Note) {
    enum class Kind(val file: String) {
        Note("captura"),

        /** Una plantilla nueva. */
        Template("plantilla"),

        /** La nota del día; su nombre es la ruta, así que uno de ayer sigue siendo de ayer. */
        Daily("diario"),
    }

    private val prefs = context.getSharedPreferences(of.file, Context.MODE_PRIVATE)

    fun load() = Writing(prefs.getString(KEY, null).orEmpty(), prefs.getString(KEY_NAME, null))

    fun save(writing: Writing) {
        // Sin texto no hay nada que guardar, y el nombre solo no dice nada.
        val kept = if (writing.text.isBlank()) Writing("") else writing
        if (kept == load()) return
        prefs.edit()
            .putString(KEY, kept.text.ifEmpty { null })
            .putString(KEY_NAME, kept.name)
            .apply()
    }

    /** [writing] ya es una nota: que no vuelva a salir, aunque la captura se haya cerrado mientras se guardaba. */
    fun saved(writing: Writing) {
        if (load().text == writing.text) save(Writing(""))
    }

    private companion object {
        const val KEY = "borrador"
        const val KEY_NAME = "nombre"
    }
}
