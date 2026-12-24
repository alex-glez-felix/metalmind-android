package io.github.alexglezfelix.metalmind

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

/** Cómo se lee el texto de una nota, aparte de sus colores. */
@Immutable
data class Reading(
    /** En veces el texto de la app. */
    val size: Float,
    /** En veces la letra; `null`, el que trae cada estilo. */
    val lineHeight: Float?,
    /** A los lados del texto. */
    val padding: Dp,
) {
    /** [style] como se lee en una nota. */
    fun of(style: TextStyle): TextStyle {
        val fontSize = style.fontSize * size
        return style.copy(fontSize = fontSize, lineHeight = lineHeight?.let { fontSize * it } ?: (style.lineHeight * size))
    }
}

/** Lo pone [MetalmindTheme]. */
val LocalReading = staticCompositionLocalOf<Reading> { error("falta MetalmindTheme") }

/** Las letras de toda la app, [times] veces más grandes. */
fun Typography.times(times: Float): Typography {
    if (times == 1f) return this
    fun TextStyle.scaled() = copy(fontSize = fontSize * times, lineHeight = lineHeight * times)
    return Typography(
        displayLarge.scaled(), displayMedium.scaled(), displaySmall.scaled(),
        headlineLarge.scaled(), headlineMedium.scaled(), headlineSmall.scaled(),
        titleLarge.scaled(), titleMedium.scaled(), titleSmall.scaled(),
        bodyLarge.scaled(), bodyMedium.scaled(), bodySmall.scaled(),
        labelLarge.scaled(), labelMedium.scaled(), labelSmall.scaled(),
    )
}
