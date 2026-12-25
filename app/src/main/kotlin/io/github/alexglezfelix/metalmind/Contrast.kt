package io.github.alexglezfelix.metalmind

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** Que un texto se lea sobre su fondo, con la medida de WCAG: de 1 (iguales) a 21 (negro sobre blanco). */
object Contrast {
    /** Lo que WCAG AA pide para el texto. */
    const val TEXT = 4.5f

    /** Para lo que se atenúa a propósito, como una tarea hecha. */
    const val FAINT = 3f

    fun ratio(a: Color, b: Color): Float {
        val (x, y) = a.luminance() + 0.05f to b.luminance() + 0.05f
        return if (x > y) x / y else y / x
    }

    /**
     * [color] como está si se lee sobre todos los [grounds]; si no, lo menos
     * aclarado u oscurecido que haga falta para llegar a [least].
     */
    fun legible(color: Color, grounds: List<Color>, least: Float = TEXT): Color = legible(color, least) { grounds }

    /** Lo mismo cuando el fondo sale del propio color, como el de un callout. */
    fun legible(color: Color, least: Float = TEXT, grounds: (Color) -> List<Color>): Color {
        fun worst(c: Color) = grounds(c).minOf { ratio(c, it) }
        if (worst(color) >= least) return color
        val towards = if (worst(Color.White) >= worst(Color.Black)) Color.White else Color.Black
        return (1..STEPS).asSequence().map { lerp(color, towards, it / STEPS.toFloat()) }.firstOrNull { worst(it) >= least } ?: towards
    }

    /**
     * El fondo [ground] como está si [text] se lee encima; si no, lo menos
     * acercado a [safe] que haga falta, donde sí se lee.
     */
    fun under(text: Color, ground: Color, safe: Color): Color {
        if (ratio(text, ground) >= TEXT) return ground
        return (1..STEPS).asSequence().map { lerp(ground, safe, it / STEPS.toFloat()) }.firstOrNull { ratio(text, it) >= TEXT } ?: safe
    }

    /** De [options], el que mejor se lee sobre [ground]; llevado a [TEXT] si ninguno llega. */
    fun over(ground: Color, options: List<Color>): Color = legible(options.maxBy { ratio(it, ground) }, listOf(ground))

    private const val STEPS = 40
}
