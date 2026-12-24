package io.github.alexglezfelix.metalmind

import android.content.Context

/**
 * Lo escrito en la captura y todavía sin guardar, en la app. Desde que la
 * captura se abre encima de Inicio, Atrás la cierra: sin esto se perdería.
 */
class CaptureDraft(context: Context) {
    private val prefs = context.getSharedPreferences("captura", Context.MODE_PRIVATE)

    fun load(): String = prefs.getString(KEY, null).orEmpty()

    fun save(text: String) {
        if (text == load()) return
        prefs.edit().apply { if (text.isBlank()) remove(KEY) else putString(KEY, text) }.apply()
    }

    /** [text] ya es una nota: que no vuelva a salir, aunque la captura se haya cerrado mientras se guardaba. */
    fun saved(text: String) {
        if (load() == text) save("")
    }

    private companion object {
        const val KEY = "borrador"
    }
}
