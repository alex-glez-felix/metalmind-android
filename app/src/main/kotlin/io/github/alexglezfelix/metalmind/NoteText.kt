package io.github.alexglezfelix.metalmind

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.alexglezfelix.metalmind.core.Indent
import io.github.alexglezfelix.metalmind.core.MathSpan
import io.github.alexglezfelix.metalmind.core.NoteLink
import io.github.alexglezfelix.metalmind.core.RichText
import io.github.alexglezfelix.metalmind.core.Styled
import io.github.alexglezfelix.metalmind.core.TagSpan
import io.github.alexglezfelix.metalmind.core.TaskBox
import io.github.alexglezfelix.metalmind.core.WebLink
import io.github.alexglezfelix.metalmind.core.TextStyle as NoteStyle

/** Colores de la nota, del tema. */
data class NoteColors(val text: Color, val link: Color, val code: Color, val muted: Color, val highlight: Color, val line: Color) {
    constructor(scheme: ColorScheme) : this(
        text = scheme.onSurface,
        link = scheme.primary,
        code = scheme.surfaceVariant,
        muted = scheme.onSurfaceVariant,
        highlight = scheme.tertiaryContainer,
        line = scheme.outlineVariant,
    )
}

/** A dónde lleva cada cosa que se toca en una nota. */
class NoteActions(val onTag: (String) -> Unit, val onLink: (String) -> Unit, val onUrl: (String) -> Unit)

/** Lo que hace falta para armar el texto de una nota: no cambia mientras se lee. */
class NoteTextStyle(
    val colors: NoteColors,
    val actions: NoteActions,
    private val measurer: TextMeasurer,
    private val density: Density,
) {
    private val linkStyle = TextLinkStyles(SpanStyle(color = colors.link))
    private val urlStyle = TextLinkStyles(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline))
    private val markers = HashMap<Pair<String, TextUnit>, TextUnit>()

    /** El texto de un bloque, con un [separator] al final para que al copiar varios no se peguen. */
    fun annotate(rich: RichText, style: TextStyle, separator: Char = LINE_SEPARATOR): AnnotatedString = buildAnnotatedString {
        // Cada línea es un párrafo: un `\n` al final de un párrafo se dibuja como
        // un renglón vacío de más. En su lugar va U+2060, que no se ve ni agrega
        // renglón, y al copiar vuelve a ser `\n`.
        val lined = rich.indents.isNotEmpty() || separator == LINE_SEPARATOR
        append(if (lined) rich.text.replace('\n', LINE_SEPARATOR) else rich.text)
        append(separator)
        if (lined) paragraphs(rich, style)
        for (span in rich.spans) {
            when (span) {
                is Styled -> addStyle(spanStyle(span.style), span.start, span.end)
                is TagSpan -> link("tag", linkStyle, span.start, span.end) { actions.onTag(span.name) }
                is NoteLink -> link("link", linkStyle, span.start, span.end) { actions.onLink(span.target) }
                is WebLink -> link("url", urlStyle, span.start, span.end) { actions.onUrl(span.url) }
                is MathSpan -> addStyle(SpanStyle(fontFamily = FontFamily.Monospace), span.start, span.end)
                is TaskBox -> Unit
            }
        }
    }

    private fun AnnotatedString.Builder.link(tag: String, style: TextLinkStyles, start: Int, end: Int, onClick: () -> Unit) =
        addLink(LinkAnnotation.Clickable(tag, style) { onClick() }, start, end)

    private fun AnnotatedString.Builder.paragraphs(rich: RichText, style: TextStyle) {
        val indents = rich.indents.associateBy { it.start }
        var start = 0
        while (true) {
            val newline = rich.text.indexOf('\n', start)
            val end = (if (newline < 0) rich.text.length else newline) + 1
            addStyle(indents[start]?.let { paragraph(it, style) } ?: ParagraphStyle(), start, end)
            if (newline < 0) break
            start = end
        }
    }

    /** Lo que sigue al ajustarse, y las demás líneas del elemento, empiezan donde su texto. */
    private fun paragraph(indent: Indent, style: TextStyle): ParagraphStyle {
        val left = style.fontSize.value * listIndentEm(indent.level)
        val text = left + markerWidth(indent.marker, style).value
        val first = if (indent.continued) text else left
        return ParagraphStyle(textIndent = TextIndent(firstLine = first.sp, restLine = text.sp))
    }

    /** El ancho real de la viñeta: con un aproximado, el texto no queda alineado. */
    private fun markerWidth(marker: String, style: TextStyle): TextUnit = markers.getOrPut(marker to style.fontSize) {
        // Un espacio duro mide lo mismo, pero al final de línea también cuenta.
        val px = measurer.measure(marker.replace(' ', '\u00A0'), style, maxLines = 1).size.width
        with(density) { px.toSp() }
    }

    private fun spanStyle(style: NoteStyle): SpanStyle = when (style) {
        NoteStyle.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
        NoteStyle.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        NoteStyle.Strike -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        NoteStyle.Highlight -> SpanStyle(background = colors.highlight)
        NoteStyle.Code -> SpanStyle(fontFamily = FontFamily.Monospace, background = colors.code, fontSize = 0.9.em)
        NoteStyle.Raw -> SpanStyle(fontFamily = FontFamily.Monospace)
        NoteStyle.Marker -> SpanStyle(color = colors.link)
        NoteStyle.Done -> SpanStyle(color = colors.muted, textDecoration = TextDecoration.LineThrough)
    }
}

/** Dónde empieza la viñeta de una lista de nivel [level]. Pasado el octavo, ya no cabe más sangría. */
fun listIndentEm(level: Int): Float = if (level == 0) 0f else 0.3f + 1.4f * (minOf(level, 8) - 1)

/** Un carácter invisible que casi nunca está en una nota. Al copiar es un salto de línea. */
const val LINE_SEPARATOR = '\u2060'

/** Lo mismo entre las celdas de una fila; al copiar es un tabulador. */
const val CELL_SEPARATOR = '\u2063'

/**
 * Lo copiado de la nota, con saltos de línea normales en vez de [LINE_SEPARATOR].
 * `SelectionContainer` copia con `LocalClipboardManager` en Compose 1.7; si al
 * actualizar pasa a `LocalClipboard`, hay que envolver ese.
 */
class NoteClipboard(private val clipboard: ClipboardManager) : ClipboardManager by clipboard {
    override fun setText(annotatedString: AnnotatedString) {
        val text = annotatedString.text.replace(LINE_SEPARATOR, '\n').replace(CELL_SEPARATOR, '\t')
        clipboard.setText(AnnotatedString(text.removeSuffix("\n").removeSuffix("\t")))
    }
}
