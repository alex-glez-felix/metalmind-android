package io.github.alexglezfelix.metalmind.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Dónde se guardan las fijadas de un vault: en la app, nunca en el vault. */
interface PinStore {
    fun load(): String?

    fun save(pins: String)
}

/**
 * Las notas fijadas de un vault, por su ruta en él (la identidad de una nota
 * en Metalmind), la última que se fijó primero. Una fijada que ya no está no
 * se olvida: puede que falte por sincronizar, o que no se haya podido leer.
 */
class PinnedNotes(private val store: PinStore) {
    private val _paths = MutableStateFlow(store.load()?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty())
    val paths: StateFlow<List<String>> = _paths.asStateFlow()

    /** Fija [path], o la quita si ya lo estaba. */
    fun toggle(path: String) = synchronized(this) {
        val now = _paths.value
        _paths.value = if (path in now) now - path else listOf(path) + now
        store.save(_paths.value.joinToString(SEPARATOR))
    }

    private companion object {
        /** Android no deja crear archivos con saltos de línea en el nombre. */
        const val SEPARATOR = "\n"
    }
}
