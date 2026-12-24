package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.ripple
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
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
import io.github.alexglezfelix.metalmind.core.Indent
import io.github.alexglezfelix.metalmind.core.MathSpan
import io.github.alexglezfelix.metalmind.core.NoteLink
import io.github.alexglezfelix.metalmind.core.RichText
import io.github.alexglezfelix.metalmind.core.Styled
import io.github.alexglezfelix.metalmind.core.TagName
import io.github.alexglezfelix.metalmind.core.TagSpan
import io.github.alexglezfelix.metalmind.core.TaskBox
import io.github.alexglezfelix.metalmind.core.WebLink
import io.github.alexglezfelix.metalmind.core.TextStyle as NoteStyle

/** A dónde lleva cada cosa que se toca en una nota. */
class NoteActions(
    val onTag: (String) -> Unit,
    val onLink: (String) -> Unit,
    val onUrl: (String) -> Unit,
    val onCopy: (String) -> Unit,
    /** Tocar una casilla; `null` si solo se ven. */
    val onTask: ((TaskBox) -> Unit)? = null,
    val isChecked: (TaskBox) -> Boolean = { it.checked },
)

/** Un texto listo para dibujarse, con las casillas y las fórmulas que van dentro de él. */
class NoteText(val text: AnnotatedString, val inline: Map<String, InlineTextContent>)

/** Lo que hace falta para armar el texto de una nota: no cambia mientras se lee. */
class NoteTextStyle(
    val colors: NoteColors,
    val actions: NoteActions,
    /** El ancho de la nota en píxeles, sin sus márgenes. */
    val width: Int,
    private val formulas: Formulas,
    /** Las fórmulas, en veces el texto. */
    private val mathScale: Float,
    private val measurer: TextMeasurer,
    private val density: Density,
    /** Los tags con color propio, por [TagName.key]. */
    private val tagColors: Map<String, Color>,
) {
    private val linkStyle = TextLinkStyles(SpanStyle(color = colors.link))
    private val tagStyle = TextLinkStyles(SpanStyle(color = colors.tag))
    private val urlStyle = TextLinkStyles(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline))
    private val markers = HashMap<Pair<String, TextUnit>, Float>()

    /** El texto de un bloque, con un [separator] al final para que al copiar varios no se peguen. */
    fun annotate(rich: RichText, style: TextStyle, room: Int = width, separator: Char = LINE_SEPARATOR): NoteText {
        val indent = with(density) { style.fontSize.toPx() } * listIndentEm((rich.indents.maxOfOrNull { it.level } ?: -1) + 1)
        val placed = rich.spans.filterIsInstance<MathSpan>().mapNotNull { span -> place(span, style, room - indent.toInt())?.let { span to it } }.toMap()
        val tasks = rich.spans.filterIsInstance<TaskBox>().associate { box ->
            // Para TalkBack, de qué es cada una.
            val end = rich.text.indexOf('\n', box.end).let { if (it < 0) rich.text.length else it }
            taskId(box) to taskBox(box, rich.text.substring(box.end, end).trim().take(TASK_LABEL))
        }
        val inline = tasks + placed.map { (span, formula) -> formulaId(span) to formula.inline() }
        return NoteText(annotate(rich, style, placed, separator), inline)
    }

    private fun place(span: MathSpan, style: TextStyle, room: Int): PlacedFormula? =
        formulas[FormulaSource(span.latex, span.display)]?.let { PlacedFormula.of(it, with(density) { style.fontSize.toPx() }, mathScale, room) }

    /** Si [span] se pudo componer. */
    fun composes(span: MathSpan) = FormulaSource(span.latex, span.display) in formulas

    private fun formulaId(span: MathSpan) = "fórmula ${span.start}"

    private fun taskId(span: TaskBox) = "tarea ${span.start}"

    private fun annotate(rich: RichText, style: TextStyle, placed: Map<MathSpan, PlacedFormula>, separator: Char) = buildAnnotatedString {
        // Cada línea es un párrafo: un `\n` al final de un párrafo se dibuja como
        // un renglón vacío de más. En su lugar va U+2060, que no se ve ni agrega
        // renglón, y al copiar vuelve a ser `\n`.
        val lined = rich.indents.isNotEmpty() || placed.isNotEmpty() || separator == LINE_SEPARATOR
        val text = if (lined) rich.text.replace('\n', LINE_SEPARATOR) else rich.text
        // Las casillas se dibujan: en algunas fuentes su carácter es un emoji.
        var at = 0
        for (span in rich.spans.filter { it is TaskBox || it in placed }.sortedBy { it.start }) {
            append(text, at, span.start)
            val id = if (span is TaskBox) taskId(span) else formulaId(span as MathSpan)
            appendInlineContent(id, text.substring(span.start, span.end))
            at = span.end
        }
        append(text, at, text.length)
        append(separator)
        if (lined) paragraphs(rich, style, placed)
        for (span in rich.spans) {
            when (span) {
                is Styled -> addStyle(spanStyle(span.style), span.start, span.end)
                is TagSpan -> {
                    val own = tagColors[TagName.key(span.name)]?.let { TextLinkStyles(SpanStyle(color = it)) }
                    link("tag", own ?: tagStyle, span.start, span.end) { actions.onTag(span.name) }
                }
                is NoteLink -> link("link", linkStyle, span.start, span.end) { actions.onLink(span.target) }
                is WebLink -> link("url", urlStyle, span.start, span.end) { actions.onUrl(span.url) }
                is MathSpan -> if (span !in placed) addStyle(SpanStyle(color = colors.badFormula, fontFamily = FontFamily.Monospace), span.start, span.end)
                is TaskBox -> Unit
            }
        }
    }

    private fun AnnotatedString.Builder.link(tag: String, style: TextLinkStyles, start: Int, end: Int, onClick: () -> Unit) =
        addLink(LinkAnnotation.Clickable(tag, style) { onClick() }, start, end)

    private fun AnnotatedString.Builder.paragraphs(rich: RichText, style: TextStyle, placed: Map<MathSpan, PlacedFormula>) {
        val indents = rich.indents.associateBy { it.start }
        var start = 0
        while (true) {
            val newline = rich.text.indexOf('\n', start)
            val end = (if (newline < 0) rich.text.length else newline) + 1
            val paragraph = indents[start]?.let { paragraph(it, style) } ?: ParagraphStyle()
            // Un renglón mide lo que diga el estilo aunque algo no quepa: una
            // fórmula alta separa los de su párrafo.
            val tallest = placed.filterKeys { it.start in start until end }.maxOfOrNull { it.value.heightEm } ?: 0f
            val line = style.lineHeight.value / style.fontSize.value
            addStyle(paragraph.copy(lineHeight = if (tallest > line) tallest.em else TextUnit.Unspecified), start, end)
            if (newline < 0) break
            start = end
        }
    }

    /** Lo que sigue al ajustarse, y las demás líneas del elemento, empiezan donde su texto. */
    private fun paragraph(indent: Indent, style: TextStyle): ParagraphStyle {
        val left = with(density) { style.fontSize.toPx() } * listIndentEm(indent.level)
        val text = left + markerWidth(indent.marker, style)
        val first = if (indent.continued) text else left
        return with(density) { ParagraphStyle(textIndent = TextIndent(firstLine = first.toSp(), restLine = text.toSp())) }
    }

    /** El ancho real de la viñeta en píxeles: con un aproximado, el texto no queda alineado. */
    private fun markerWidth(marker: String, style: TextStyle): Float = markers.getOrPut(marker to style.fontSize) {
        val task = marker[0] == '☐' || marker[0] == '☑'
        // Un espacio duro mide lo mismo, pero al final de línea también cuenta.
        val text = (if (task) marker.substring(1) else marker).replace(' ', '\u00A0')
        val px = measurer.measure(text, style, maxLines = 1).size.width
        px + if (task) with(density) { style.fontSize.toPx() } * TASK_EM else 0f
    }

    private fun taskBox(box: TaskBox, label: String) = InlineTextContent(
        Placeholder(TASK_EM.em, TASK_EM.em, PlaceholderVerticalAlign.TextCenter),
    ) {
        val checked = actions.isChecked(box)
        val touch = actions.onTask?.let { onTask ->
            // Se dibuja chica, pero se puede tocar en los 48 dp de alrededor.
            Modifier
                .toggleable(value = checked, interactionSource = null, indication = ripple(bounded = false), role = Role.Checkbox) { onTask(box) }
                .semantics { contentDescription = label }
        } ?: Modifier
        Canvas(Modifier.fillMaxSize().then(touch)) {
            val side = size.minDimension
            val stroke = side * 0.09f
            val edge = side * 0.08f
            val box = Size(side - 2 * edge, side - 2 * edge)
            val corner = CornerRadius(side * 0.18f)
            if (checked) {
                drawRoundRect(colors.checkbox, Offset(edge, edge), box, corner)
                val tick = Path().apply {
                    moveTo(side * 0.28f, side * 0.52f)
                    lineTo(side * 0.44f, side * 0.67f)
                    lineTo(side * 0.73f, side * 0.35f)
                }
                drawPath(tick, colors.onCheckbox, style = Stroke(side * 0.11f, cap = StrokeCap.Round))
            } else {
                val inset = edge + stroke / 2
                drawRoundRect(colors.muted, Offset(inset, inset), Size(side - 2 * inset, side - 2 * inset), corner, Stroke(stroke))
            }
        }
    }

    private fun spanStyle(style: NoteStyle): SpanStyle = when (style) {
        NoteStyle.Bold -> SpanStyle(color = colors.bold, fontWeight = FontWeight.Bold)
        NoteStyle.Italic -> SpanStyle(color = colors.italic, fontStyle = FontStyle.Italic)
        NoteStyle.Strike -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        NoteStyle.Highlight -> SpanStyle(background = colors.highlight)
        NoteStyle.Code -> SpanStyle(color = colors.inlineCode, fontFamily = FontFamily.Monospace, background = colors.inlineCodeGround, fontSize = 0.9.em)
        NoteStyle.Raw -> SpanStyle(fontFamily = FontFamily.Monospace)
        NoteStyle.Marker -> SpanStyle(color = colors.marker)
        NoteStyle.Done -> SpanStyle(color = colors.done, textDecoration = TextDecoration.LineThrough)
    }
}

/** Dónde empieza la viñeta de una lista de nivel [level]. Pasado el octavo, ya no cabe más sangría. */
fun listIndentEm(level: Int): Float = if (level == 0) 0f else 0.3f + 1.4f * (minOf(level, 8) - 1)

/** Lo que mide una casilla de lado. */
private const val TASK_EM = 1.15f
private const val TASK_LABEL = 80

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
