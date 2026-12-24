package io.github.alexglezfelix.metalmind.core

/** Lo que se está escribiendo en la captura: el texto y, si se le puso, el nombre de la nota. */
data class Writing(val text: String, val name: String? = null)

/**
 * La plantilla que se puso en la captura: lo que había antes ([before]) y cómo
 * quedó ([filled]). Mientras no se escriba nada más, es solo una propuesta:
 * elegir otra la cambia en vez de meterla dentro, y salir no la deja de
 * borrador.
 */
data class CaptureTemplate(val before: Writing, val filled: Writing) {
    /** Lo que la persona escribió de verdad, si en la captura está [now]. */
    fun own(now: Writing): Writing = if (now.text == filled.text) before else now
}
