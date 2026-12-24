package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alexglezfelix.metalmind.core.Block
import io.github.alexglezfelix.metalmind.core.Quote
import io.github.alexglezfelix.metalmind.core.RichText

/** Un bloque, o un pedazo de uno muy largo, para que solo se arme lo que se ve. */
class NotePiece(val block: Block, val from: Int = 0, val to: Int = 0, val last: Boolean = true)

/** Los bloques de una nota en pedazos: el código cada [CODE_CHUNK_LINES] líneas y las tablas cada [TABLE_CHUNK_ROWS] filas. */
fun notePieces(blocks: List<Block>): List<NotePiece> = blocks.flatMap { block ->
    when (block) {
        is Block.Code -> pieces(block, block.code.count { it == '\n' } + 1, CODE_CHUNK_LINES)
        is Block.Table -> pieces(block, block.rows.size, TABLE_CHUNK_ROWS)
        else -> listOf(NotePiece(block))
    }
}

/** Por cada bloque, dónde empieza en [pieces]. */
fun pieceStarts(pieces: List<NotePiece>): List<Int> = pieces.indices.filter { pieces[it].from == 0 }

private fun pieces(block: Block, count: Int, chunk: Int): List<NotePiece> =
    if (count <= chunk) {
        listOf(NotePiece(block, 0, count))
    } else {
        (0 until count step chunk).map { NotePiece(block, it, minOf(it + chunk, count), last = it + chunk >= count) }
    }

/** El bloque [index] de [pieces], con la separación del de arriba y dentro de sus citas y su lista. */
@Composable
fun NoteBlock(pieces: List<NotePiece>, index: Int, text: NoteTextStyle, images: NoteImages) {
    val piece = pieces[index]
    val block = piece.block
    val quotes = block.frame.quotes
    val before = pieces.getOrNull(index - 1)?.block
    val after = pieces.getOrNull(index + 1)?.block
    // Las citas que siguen de un bloque a otro no se cortan entre los dos.
    val opened = shared(quotes, before?.frame?.quotes.orEmpty())
    val closed = shared(quotes, after?.frame?.quotes.orEmpty())
    val top = if (quotes.drop(opened).any { it.callout != null }) CALLOUT_EDGE else 0.dp
    val bottom = if (quotes.drop(closed).any { it.callout != null }) CALLOUT_EDGE else 0.dp
    val end = if (quotes.any { it.callout != null }) CALLOUT_EDGE else 0.dp
    // Dentro de una lista, alineado con el texto del elemento.
    val body = LocalReading.current.of(MaterialTheme.typography.bodyLarge)
    val indent = with(LocalDensity.current) { (body.fontSize * listIndentEm(block.frame.level + 1)).toDp() }
    Column(Modifier.fillMaxWidth()) {
        val gap = if (before == null) 0.dp else gap(before, piece)
        if (gap > 0.dp) Box(Modifier.fillMaxWidth().height(gap).quoteBars(quotes.take(opened), text.colors))
        Box(
            Modifier
                .fillMaxWidth()
                .quoteBars(quotes, text.colors)
                .padding(start = QUOTE_STEP * quotes.size + if (block.frame.level > 0) indent else 0.dp, top = top, end = end, bottom = bottom),
        ) {
            val quoted = quotes.isNotEmpty() && quotes.last().callout == null
            val color = if (quoted) text.colors.quote else text.colors.text
            val margins = QUOTE_STEP * quotes.size + end + if (block.frame.level > 0) indent else 0.dp
            val room = text.width - with(LocalDensity.current) { margins.roundToPx() }
            when (block) {
                is Block.Paragraphs -> RichBlock(block.rich, body.copy(color = color), text, room)
                is Block.Heading -> RichBlock(block.rich, headingStyle(block.level).copy(color = if (quoted) color else text.colors.heading), text, room)
                is Block.CalloutTitle -> CalloutTitle(block, body, text, room)
                is Block.Image -> NoteImage(block, images, text.colors)
                is Block.Code -> CodeBlock(piece, text)
                is Block.Math -> FormulaBlock(block, body.copy(color = color), text)
                is Block.Table -> NoteTable(block.header, block.rows.subList(piece.from, piece.to), block.aligns, text)
                is Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 8.dp), color = text.colors.muted)
            }
        }
    }
}

@Composable
private fun RichBlock(rich: RichText, style: TextStyle, text: NoteTextStyle, room: Int) {
    val content = remember(rich, style, text, room) { text.annotate(rich, style, room) }
    Text(content.text, style = style, inlineContent = content.inline)
}

@Composable
private fun CalloutTitle(block: Block.CalloutTitle, body: TextStyle, text: NoteTextStyle, room: Int) {
    val look = CalloutLook.of(block.kind)
    val color = text.colors.callouts.getValue(look)
    Row {
        if (look.icon != null) {
            // Tan alto como el renglón, para quedar a la altura del título.
            val line = with(LocalDensity.current) { (body.fontSize.toPx() * body.lineHeight.value / body.fontSize.value).toDp() }
            Icon(look.icon, contentDescription = null, tint = color, modifier = Modifier.height(line).padding(end = 8.dp).width(line * 0.8f))
        }
        RichBlock(block.rich, body.copy(color = color, fontWeight = FontWeight.Bold), text, room)
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle {
    val type = MaterialTheme.typography
    val body = LocalReading.current.of(type.bodyLarge)
    LocalLook.current.headings?.get(level - 1)?.let { (size, weight) ->
        val fontSize = body.fontSize * size
        return body.copy(fontSize = fontSize, lineHeight = fontSize * HEADING_LINE, letterSpacing = 0.sp, fontWeight = FontWeight(weight))
    }
    val style = when (level) {
        1 -> type.headlineSmall
        2 -> type.titleLarge
        3 -> type.titleMedium.copy(fontSize = type.bodyLarge.fontSize * 1.12f)
        else -> body
    }
    return style.copy(fontWeight = FontWeight.Bold)
}

/** Una fórmula en su propio bloque: centrada, o desplazable de lado si no cabe. Si no se pudo componer, como está escrita. */
@Composable
private fun FormulaBlock(block: Block.Math, style: TextStyle, text: NoteTextStyle) {
    if (!text.composes(block.span)) {
        Text(block.rich.text + LINE_SEPARATOR, style = monospace(), color = text.colors.badFormula.takeOrElse { text.colors.muted })
        return
    }
    val content = remember(block, style, text) { text.annotate(block.rich, style, room = Int.MAX_VALUE) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Text(
            content.text,
            style = style.copy(textAlign = TextAlign.Center),
            softWrap = false,
            inlineContent = content.inline,
            modifier = Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
        )
    }
}

@Composable
private fun CodeBlock(piece: NotePiece, text: NoteTextStyle) {
    val block = piece.block as Block.Code
    val code = remember(piece) { block.code.split('\n').subList(piece.from, piece.to).joinToString("\n") }
    val first = piece.from == 0
    val top = if (first) 8.dp else 0.dp
    val bottom = if (piece.last) 8.dp else 0.dp
    Column(Modifier.fillMaxWidth().background(text.colors.codeGround, RoundedCornerShape(top, top, bottom, bottom))) {
        if (first) {
            DisableSelection {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        block.language,
                        style = MaterialTheme.typography.labelMedium,
                        color = text.colors.fenceInfo,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    )
                    IconButton(onClick = { text.actions.onCopy(block.code) }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_copy),
                            contentDescription = stringResource(R.string.copy_code),
                            tint = text.colors.fenceInfo,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = if (piece.last) 12.dp else 0.dp)) {
            Text(code + LINE_SEPARATOR, style = monospace(), softWrap = false)
        }
    }
}

@Composable
private fun monospace() = LocalReading.current.of(MaterialTheme.typography.bodyMedium).copy(fontFamily = FontFamily.Monospace)

/** Cuánto se separa [piece] de [before]. Las líneas en blanco de la nota junto a un bloque no se ven: esto las reemplaza. */
private fun gap(before: Block, piece: NotePiece): Dp {
    val block = piece.block
    return when {
        // Pedazos del mismo bloque, o un texto largo cortado en dos.
        before === block -> if (block is Block.Table) 8.dp else 0.dp
        before is Block.Paragraphs && block is Block.Paragraphs && before.frame == block.frame -> 0.dp
        block is Block.Heading -> if (block.level <= 2) 22.dp else 16.dp
        before is Block.Heading -> 6.dp
        before is Block.CalloutTitle -> 4.dp
        else -> 10.dp
    }
}

/** Cuántas citas de [a], de fuera hacia dentro, son también de [b]. */
private fun shared(a: List<Quote>, b: List<Quote>): Int = a.zip(b).takeWhile { (x, y) -> x.id == y.id }.size

private fun Modifier.quoteBars(quotes: List<Quote>, colors: NoteColors): Modifier = if (quotes.isEmpty()) {
    this
} else {
    drawBehind {
        quotes.forEachIndexed { n, quote ->
            val x = (QUOTE_STEP * n).toPx()
            val color = quote.callout?.let { colors.callouts.getValue(CalloutLook.of(it)) } ?: colors.quote.copy(alpha = 0.5f)
            if (quote.callout != null) tint(color, x)
            drawRect(color, Offset(x, 0f), Size(QUOTE_BAR.toPx(), size.height))
        }
    }
}

private fun DrawScope.tint(color: Color, x: Float) =
    drawRect(color.copy(alpha = CALLOUT_TINT), Offset(x, 0f), Size(size.width - x, size.height))

private val QUOTE_STEP = 14.dp
private val QUOTE_BAR = 3.dp
private val CALLOUT_EDGE = 8.dp
private const val CODE_CHUNK_LINES = 200

/** El interlineado de un encabezado: es más grande, y con el del texto quedaría muy suelto. */
private const val HEADING_LINE = 1.3f
