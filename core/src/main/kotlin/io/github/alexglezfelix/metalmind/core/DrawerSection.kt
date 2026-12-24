package io.github.alexglezfelix.metalmind.core

/** Las secciones del panel lateral que se pliegan. Se recuerda cuáles quedaron plegadas, por su [key]. */
enum class DrawerSection(private val key: String) {
    Folders("carpetas"),
    Tags("tags"),
    Templates("plantillas"),
    ;

    companion object {
        fun keys(closed: Set<DrawerSection>): Set<String> = closed.mapTo(HashSet()) { it.key }

        /** Las plegadas según lo guardado; sin nada guardado, ninguna. */
        fun closed(keys: Set<String>?): Set<DrawerSection> = entries.filterTo(HashSet()) { it.key in keys.orEmpty() }
    }
}
