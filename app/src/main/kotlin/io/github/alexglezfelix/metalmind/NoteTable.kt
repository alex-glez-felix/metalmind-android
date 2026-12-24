package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.Align
import io.github.alexglezfelix.metalmind.core.RichText

/** Cuántas filas de una tabla larga van en cada pedazo: solo se arman los que se ven. */
const val TABLE_CHUNK_ROWS = 40

/**
 * Una tabla (o un pedazo, con su encabezado): cada columna mide lo que su
 * celda más ancha, y si no caben se ajustan en varios renglones y la tabla se
 * desplaza de lado.
 */
@Composable
fun NoteTable(header: List<RichText>, rows: List<List<RichText>>, aligns: List<Align>, text: NoteTextStyle, modifier: Modifier = Modifier) {
    val columns = aligns.size
    val line = text.colors.line
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val viewport = constraints.maxWidth
        Layout(
            content = {
                NoteRow(header, aligns, text, head = true, last = rows.isEmpty())
                rows.forEachIndexed { n, row -> NoteRow(row, aligns, text, head = false, last = n == rows.lastIndex) }
            },
            modifier = Modifier.horizontalScroll(rememberScrollState()).border(1.dp, line),
        ) { cells, _ ->
            val natural = IntArray(columns) { c ->
                (c until cells.size step columns).maxOf { cells[it].maxIntrinsicWidth(Constraints.Infinity) }
            }
            // Ninguna menos ancha que su palabra (o su fórmula) más larga, mientras quepa en la pantalla.
            val cap = minOf(MAX_COLUMN.roundToPx(), viewport * 3 / 4)
            val caps = IntArray(columns) { c ->
                val word = (c until cells.size step columns).maxOf { cells[it].minIntrinsicWidth(Constraints.Infinity) }
                maxOf(cap, minOf(word, viewport))
            }
            val widths = TableWidths.fit(natural, viewport, caps)
            val heights = IntArray(cells.size / columns) { r ->
                (0 until columns).maxOf { c -> cells[r * columns + c].maxIntrinsicHeight(widths[c]) }
            }
            // Todas las celdas de una fila igual de altas: cada una dibuja sus bordes.
            val placed = cells.mapIndexed { n, cell -> cell.measure(Constraints.fixed(widths[n % columns], heights[n / columns])) }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in heights.indices) {
                    var x = 0
                    for (c in 0 until columns) {
                        placed[r * columns + c].place(x, y)
                        x += widths[c]
                    }
                    y += heights[r]
                }
            }
        }
    }
}

@Composable
private fun NoteRow(cells: List<RichText>, aligns: List<Align>, text: NoteTextStyle, head: Boolean, last: Boolean) {
    val base = LocalReading.current.of(MaterialTheme.typography.bodyMedium)
    val line = text.colors.line
    cells.forEachIndexed { c, cell ->
        val end = c == cells.lastIndex
        val style = base.copy(
            fontWeight = if (head) FontWeight.Bold else null,
            textAlign = when (aligns[c]) {
                Align.Start -> TextAlign.Start
                Align.Center -> TextAlign.Center
                Align.End -> TextAlign.End
            },
        )
        val content = remember(cell, text, style) {
            text.annotate(cell, style, separator = if (end) LINE_SEPARATOR else CELL_SEPARATOR)
        }
        Text(
            content.text,
            style = style,
            inlineContent = content.inline,
            modifier = Modifier
                .then(if (head) Modifier.background(text.colors.tableHead) else Modifier)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    val (right, bottom) = size.width - stroke / 2 to size.height - stroke / 2
                    if (!end) drawLine(line, Offset(right, 0f), Offset(right, size.height), stroke)
                    if (!last) drawLine(line, Offset(0f, bottom), Offset(size.width, bottom), stroke)
                }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/** Lo más ancho que se pone una columna cuando la tabla no cabe: de ahí en más, sigue en otro renglón. */
private val MAX_COLUMN = 260.dp

/** El reparto del ancho entre las columnas, aparte para probarlo sin Android. */
object TableWidths {
    /**
     * Cada columna con su ancho [natural] si caben en [viewport]. Si no, las
     * anchas se quedan en su tope de [caps], y lo que sobre de la pantalla se les reparte.
     */
    fun fit(natural: IntArray, viewport: Int, caps: IntArray): IntArray {
        if (natural.sum() <= viewport) return natural
        val widths = IntArray(natural.size) { minOf(natural[it], caps[it]) }
        var spare = viewport - widths.sum()
        // De la que menos le falta a la que más: así ninguna recibe de más.
        val short = natural.indices.filter { natural[it] > widths[it] }.sortedBy { natural[it] - widths[it] }
        short.forEachIndexed { n, c ->
            if (spare <= 0) return widths
            val extra = minOf(natural[c] - widths[c], spare / (short.size - n))
            widths[c] += extra
            spare -= extra
        }
        return widths
    }
}
