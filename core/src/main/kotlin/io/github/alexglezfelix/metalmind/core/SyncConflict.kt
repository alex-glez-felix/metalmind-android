package io.github.alexglezfelix.metalmind.core

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * Una copia que Syncthing apartó porque la nota cambió en dos equipos antes de
 * sincronizar: `nota.sync-conflict-20261224-103200-ABCDEF7.md`, junto a la
 * original. Para lo demás es una nota como cualquiera; la app no la borra ni la
 * mezcla.
 */
data class SyncConflict(
    /** La ruta de la nota de la que es copia, que puede ya no estar. */
    val original: String,
    /** Cuándo se apartó, con la hora del equipo que lo hizo. */
    val at: LocalDateTime,
) {
    companion object {
        private const val MARK = ".sync-conflict-"

        // Lo del final es el equipo que hizo el otro cambio. Sin él también vale: basta la fecha.
        private val NAME = Regex("(.+)\\.sync-conflict-([0-9]{8}-[0-9]{6})(?:-[A-Z0-9]+)?(\\.[^.]+)")
        private val DATE = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss").withResolverStyle(ResolverStyle.STRICT)

        /** De qué nota es copia la de [path], o `null` si no es una copia en conflicto. */
        fun of(path: String): SyncConflict? {
            if (MARK !in path) return null
            val folder = path.substringBeforeLast('/', "")
            val (stem, date, extension) = NAME.matchEntire(path.substringAfterLast('/'))?.destructured ?: return null
            val at = try {
                LocalDateTime.parse(date, DATE)
            } catch (_: DateTimeException) {
                return null
            }
            return SyncConflict((if (folder.isEmpty()) "" else "$folder/") + stem + extension, at)
        }
    }
}

/** Lo que la nota [path] tiene que ver con un conflicto; `null` si nada. */
sealed interface ConflictInfo {
    /** Es una copia; [original] es la nota de la que salió, si sigue en el vault. */
    data class Copy(val conflict: SyncConflict, val original: String?) : ConflictInfo

    /** Tiene copias: cada una con su id, la más reciente primero. */
    data class Copies(val copies: List<Pair<String, SyncConflict>>) : ConflictInfo
}

fun VaultIndex.conflictInfo(path: String): ConflictInfo? {
    val notes = notes(NoteSource.InFolder(path.substringBeforeLast('/', "")))
    SyncConflict.of(path)?.let { conflict ->
        return ConflictInfo.Copy(conflict, notes.firstOrNull { it.path == conflict.original }?.id)
    }
    val copies = notes.mapNotNull { note -> SyncConflict.of(note.path)?.takeIf { it.original == path }?.let { note.id to it } }
    return if (copies.isEmpty()) null else ConflictInfo.Copies(copies.sortedByDescending { it.second.at })
}
