package io.github.alexglezfelix.metalmind.core

/** De dónde salen las notas de una lista, como en la lista de notas de Metalmind. */
sealed interface NoteSource {
    /** Las de una carpeta y sus subcarpetas; con la ruta vacía, todas. */
    data class InFolder(val path: String) : NoteSource

    /** Las que tienen un tag; [name] sin `#`. */
    data class Tagged(val name: String) : NoteSource

    /** El buzón: las notas sin tags. */
    data object Inbox : NoteSource
}

/** Lo que se puede ver desde Inicio. */
sealed interface Place {
    data object Home : Place

    data class Notes(val source: NoteSource) : Place

    data class Note(val id: String) : Place

    data object Settings : Place
}

/**
 * Por dónde se llegó a lo que se ve, para que Atrás vuelva por el mismo
 * camino: de la nota a su lista, de la lista a Inicio, y de Inicio afuera.
 * [places] es lo que hay encima de Inicio, que siempre está debajo.
 */
data class HomeStack(val places: List<Place> = emptyList()) {
    val current: Place get() = places.lastOrNull() ?: Place.Home

    /** La lista de la que se vino; con dos paneles, la que se ve junto a la nota. */
    val list: Place get() = places.lastOrNull { it is Place.Notes } ?: Place.Home

    /** A una lista del panel lateral: reemplaza la que hubiera, así Atrás va a Inicio. */
    fun goTo(source: NoteSource) = HomeStack(listOf(Place.Notes(source)))

    /** Una nota de la lista que se ve: reemplaza la que hubiera abierta junto a ella. */
    fun show(id: String) = HomeStack(places.dropLastWhile { it !is Place.Notes } + Place.Note(id))

    /** Encima de lo que se ve: un `[[link]]` o un `#tag` de una nota, o los ajustes. */
    fun open(place: Place) = HomeStack(places + place)

    /** Un paso atrás, o `null` si ya se está en Inicio: toca salir. */
    fun back(): HomeStack? = if (places.isEmpty()) null else HomeStack(places.dropLast(1))

    /** Sin la nota [id], que ya no está: Atrás tampoco vuelve a ella. */
    fun without(id: String) = HomeStack(places.filterNot { it == Place.Note(id) })

    /** Para guardarlo si el sistema mata la app; [decode] lo lee. */
    fun encode(): List<String> = places.map { place ->
        when (place) {
            Place.Home -> HOME
            Place.Settings -> SETTINGS
            is Place.Note -> NOTE + place.id
            is Place.Notes -> when (val source = place.source) {
                NoteSource.Inbox -> INBOX
                is NoteSource.InFolder -> FOLDER + source.path
                is NoteSource.Tagged -> TAG + source.name
            }
        }
    }

    companion object {
        private const val HOME = "inicio"
        private const val SETTINGS = "ajustes"
        private const val INBOX = "buzon"
        private const val NOTE = "nota:"
        private const val FOLDER = "carpeta:"
        private const val TAG = "tag:"

        fun decode(saved: List<String>) = HomeStack(
            saved.mapNotNull {
                when {
                    it == SETTINGS -> Place.Settings
                    it == INBOX -> Place.Notes(NoteSource.Inbox)
                    it.startsWith(NOTE) -> Place.Note(it.removePrefix(NOTE))
                    it.startsWith(FOLDER) -> Place.Notes(NoteSource.InFolder(it.removePrefix(FOLDER)))
                    it.startsWith(TAG) -> Place.Notes(NoteSource.Tagged(it.removePrefix(TAG)))
                    else -> null
                }
            },
        )
    }
}
