package io.github.alexglezfelix.metalmind.core

/** Lo que se ve al abrir la app desde su icono ("Al abrir la app", en Ajustes). */
enum class StartScreen(val key: String) {
    Home("inicio"),
    Capture("captura"),
    ;

    companion object {
        /**
         * Android no abre la app de nuevo si seguía viva: trae lo que se veía.
         * Pasado este rato, y sin nada a medias, se vuelve a la pantalla
         * elegida; antes no, para poder ir a otra app a copiar algo.
         */
        const val STALE_MILLIS = 5 * 60_000L

        fun of(key: String?): StartScreen = entries.firstOrNull { it.key == key } ?: Home

        /** Si se salió de la app en [leftAt] (0 si no se salió) hace ya un rato. */
        fun isStale(leftAt: Long, now: Long): Boolean = leftAt > 0 && now - leftAt >= STALE_MILLIS
    }
}
