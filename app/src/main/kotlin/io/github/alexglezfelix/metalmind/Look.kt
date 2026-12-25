package io.github.alexglezfelix.metalmind

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.github.alexglezfelix.metalmind.core.Theme
import io.github.alexglezfelix.metalmind.core.ThemeHeading

/** Colores de la nota. Uno en `Unspecified` es el del texto que lo rodea. */
@Immutable
data class NoteColors(
    val text: Color,
    val heading: Color,
    val bold: Color,
    val italic: Color,
    val link: Color,
    val tag: Color,
    val inlineCode: Color,
    val inlineCodeGround: Color,
    val codeGround: Color,
    val fenceInfo: Color,
    val tableHead: Color,
    val quote: Color,
    val marker: Color,
    val checkbox: Color,
    val onCheckbox: Color,
    val done: Color,
    val highlight: Color,
    val muted: Color,
    val line: Color,
    /** El LaTeX de una fórmula que no se pudo componer. */
    val badFormula: Color,
    val callouts: Map<CalloutLook, Color>,
) {
    /** Los de siempre, de los colores del teléfono. */
    constructor(scheme: ColorScheme) : this(
        text = scheme.onSurface,
        heading = scheme.onSurface,
        bold = Color.Unspecified,
        italic = Color.Unspecified,
        link = scheme.primary,
        tag = scheme.primary,
        inlineCode = Color.Unspecified,
        inlineCodeGround = scheme.surfaceVariant,
        codeGround = scheme.surfaceVariant,
        fenceInfo = scheme.onSurfaceVariant,
        tableHead = scheme.surfaceVariant,
        quote = scheme.onSurfaceVariant,
        marker = scheme.primary,
        checkbox = scheme.primary,
        onCheckbox = scheme.onPrimary,
        done = scheme.onSurfaceVariant,
        highlight = scheme.tertiaryContainer,
        muted = scheme.onSurfaceVariant,
        line = scheme.outlineVariant,
        badFormula = Color.Unspecified,
        callouts = CalloutLook.entries.associateWith { it.color(onDark = scheme.surface.luminance() < 0.5f) },
    )
}

/** Cómo se ve toda la app: los colores del teléfono o un tema de Metalmind. */
@Immutable
class Look(
    val scheme: ColorScheme,
    val note: NoteColors,
    /** El fondo del texto seleccionado; `null` con los colores del teléfono, que ya traen el suyo. */
    val selection: Color? = null,
    /** Los tags fuera del texto: el panel lateral y el principio de una nota. */
    val tagMark: Color = Color.Unspecified,
    /** Los colores con nombre que da el tema para los tags, por su nombre en español. */
    val palette: Map<String, Color> = emptyMap(),
    /** De `h1` a `h6`, en veces el texto; `null` con los tamaños de Material. */
    val headings: List<ThemeHeading>? = null,
    /** El texto de las notas, en veces el de la app, y su interlineado; `null`, el de Material. */
    val textSize: Float = 1f,
    val lineHeight: Float? = null,
    /** Las fórmulas, en veces el texto que las rodea. Las letras de KaTeX son más chicas que las de Android. */
    val mathScale: Float = 1.12f,
) {
    val dark: Boolean get() = scheme.background.luminance() < 0.5f

    companion object {
        /** Los colores del fondo de pantalla o, antes de Android 12, los de Material. */
        fun phone(context: Context, dark: Boolean): Look {
            val scheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            return Look(scheme, NoteColors(scheme))
        }

        /**
         * Un tema del escritorio: cada parte de la app con la clave de lo que se le
         * parece allá. Los colores de texto que no se leen sobre su fondo se
         * aclaran u oscurecen lo justo ([Contrast]). El texto normal es uno para
         * toda la app, y se elige por el fondo de la pantalla: los demás fondos
         * donde cae se acercan a ese si hace falta, y no al revés.
         */
        fun of(theme: Theme): Look {
            fun raw(key: String) = theme[key].let { Color(0xFF000000 or it.rgb.toLong()).copy(alpha = it.alpha) }
            val background = raw("ui.background").compositeOver(Color.Black)
            fun ground(key: String) = raw(key).compositeOver(background)
            val foreground = Contrast.legible(ground("ui.foreground"), listOf(background))

            /** Un fondo con texto normal encima. */
            fun under(key: String) = Contrast.under(foreground, ground(key), background)
            val panel = under("ui.panel_background")
            val menu = under("ui.menu_background")
            val raised = under("roles.raised")
            val selected = under("ui.picker_selected")
            val code = ground("syntax.code_background")
            val block = under("syntax.code_block_background")
            val highlight = under("syntax.highlight")
            // Donde cae el texto normal: la pantalla, el panel, los menús y una fila elegida.
            val grounds = listOf(background, panel, menu, raised, selected)
            fun text(key: String, on: List<Color> = listOf(background), least: Float = Contrast.TEXT) =
                Contrast.legible(ground(key), on, least)

            val muted = text("roles.text_muted", grounds)
            val accent = text("roles.accent", grounds)
            val error = text("ui.error", grounds)
            val warning = text("roles.warning", grounds)
            val onAccent = Contrast.over(accent, listOf(background, foreground))
            val inverse = Contrast.over(foreground, listOf(background))

            val scheme = ColorScheme(
                primary = accent,
                onPrimary = onAccent,
                primaryContainer = accent,
                onPrimaryContainer = onAccent,
                inversePrimary = Contrast.legible(accent, listOf(foreground)),
                secondary = accent,
                onSecondary = onAccent,
                secondaryContainer = selected,
                onSecondaryContainer = foreground,
                tertiary = warning,
                onTertiary = Contrast.over(warning, listOf(background, foreground)),
                tertiaryContainer = highlight,
                onTertiaryContainer = foreground,
                background = background,
                onBackground = foreground,
                surface = background,
                onSurface = foreground,
                // Material saca el color de lo que va encima buscando a qué fondo se
                // parece: este y `errorContainer` no pueden ser iguales a los de paneles
                // y menús, o su texto saldría atenuado o en rojo.
                surfaceVariant = selected,
                onSurfaceVariant = muted,
                surfaceTint = accent,
                // Los avisos de abajo, al revés que la pantalla para que se noten.
                inverseSurface = foreground,
                inverseOnSurface = inverse,
                error = error,
                onError = Contrast.over(error, listOf(background, foreground)),
                errorContainer = error.copy(alpha = 0.2f).compositeOver(background),
                onErrorContainer = foreground,
                outline = ground("roles.border_strong"),
                outlineVariant = ground("roles.border_subtle"),
                scrim = Color.Black,
                surfaceBright = raised,
                surfaceDim = panel,
                surfaceContainerLowest = background,
                surfaceContainerLow = panel,
                surfaceContainer = menu,
                surfaceContainerHigh = raised,
                surfaceContainerHighest = raised,
            )
            fun unlessText(key: String): Color =
                if (theme[key] == theme["ui.foreground"]) Color.Unspecified else text(key)
            val checkbox = text("syntax.checkbox")
            val note = NoteColors(
                text = foreground,
                heading = text("syntax.heading"),
                bold = unlessText("syntax.bold"),
                italic = unlessText("syntax.italic"),
                link = text("syntax.link"),
                tag = text("syntax.tag"),
                inlineCode = text("syntax.code", listOf(code)),
                inlineCodeGround = code,
                codeGround = block,
                fenceInfo = text("syntax.fence_info", listOf(block)),
                tableHead = raised,
                quote = text("syntax.quote"),
                marker = text("syntax.list_marker"),
                checkbox = checkbox,
                onCheckbox = Contrast.over(checkbox, listOf(background, foreground)),
                done = text("syntax.task_done", least = Contrast.FAINT),
                // Con su transparencia, si no hubo que tocarlo.
                highlight = if (highlight == ground("syntax.highlight")) raw("syntax.highlight") else highlight,
                muted = muted,
                line = ground("roles.border_subtle"),
                badFormula = text("ui.error"),
                callouts = CalloutLook.entries.associateWith { look ->
                    // El callout se tiñe de su color: su título va sobre los dos.
                    Contrast.legible(ground(look.key)) { listOf(background, it.copy(alpha = CALLOUT_TINT).compositeOver(background)) }
                },
            )
            return Look(
                scheme = scheme,
                note = note,
                selection = raw("ui.selection"),
                tagMark = text("syntax.tag", listOf(background, panel, selected)),
                palette = listOf("rojo", "naranja", "amarillo", "verde", "cian", "morado")
                    .withIndex().associate { (n, name) -> name to ground("ui.board_color_${n + 1}") },
                headings = theme.headings,
                textSize = theme.textSize,
                lineHeight = theme.lineHeight,
                mathScale = theme.mathSize,
            )
        }
    }
}

/** Cómo se ve la app aquí. Lo pone [MetalmindTheme]. */
val LocalLook = staticCompositionLocalOf<Look> { error("falta MetalmindTheme") }
