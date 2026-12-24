package io.github.alexglezfelix.metalmind.core

/** Un tramo de [RichText.text] con estilo, tocable o que se dibuja aparte: de [start] a [end] (sin incluir). */
sealed interface Span {
    val start: Int
    val end: Int

    /** El mismo tramo en otro sitio del texto. */
    fun at(start: Int, end: Int): Span
}

/** Cómo se ve un tramo de texto. */
enum class TextStyle {
    Bold, Italic, Strike, Highlight, Code,

    /** Una línea que se queda como está escrita, en monoespaciada: una tabla a medias. */
    Raw,

    /** La viñeta, el número o la casilla de un elemento de lista. */
    Marker,

    /** El texto de una tarea hecha. */
    Done,
}

data class Styled(override val start: Int, override val end: Int, val style: TextStyle) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/** Un `#tag`; [name] sin `#`. */
data class TagSpan(override val start: Int, override val end: Int, val name: String) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/** Un link a otra nota del vault; [target] como lo resuelve [VaultIndex.resolve]. */
data class NoteLink(override val start: Int, override val end: Int, val target: String) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/** Un link a fuera del vault (`https:`, `mailto:`…). */
data class WebLink(override val start: Int, override val end: Int, val url: String) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/** La casilla de una tarea: un solo carácter (`☐` o `☑`). */
data class TaskBox(
    override val start: Int,
    override val end: Int,
    val checked: Boolean,
    /** Dónde está su marca en la nota, lo de entre los corchetes: el renglón, desde cero, y la columna. */
    val line: Int,
    val column: Int,
) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/**
 * Una fórmula en la línea; [latex] sin sus `$`, y [display] si va entre `$$`.
 * El texto del tramo es la fórmula como está escrita, por si no se puede componer.
 */
data class MathSpan(override val start: Int, override val end: Int, val latex: String, val display: Boolean) : Span {
    override fun at(start: Int, end: Int) = copy(start = start, end = end)
}

/**
 * Una línea de lista: [level] desde 1, y [marker] la viñeta que lleva (`• `, `12. `),
 * que las líneas que siguen al ajustarse no repiten. Con [continued] es otra
 * línea del mismo elemento: sin viñeta, alineada con su texto.
 */
data class Indent(val start: Int, val end: Int, val level: Int, val marker: String, val continued: Boolean = false)

/** Texto sin sus marcas de markdown, con lo que llevaba. */
data class RichText(val text: String, val spans: List<Span> = emptyList(), val indents: List<Indent> = emptyList())

/**
 * Una cita abierta; [callout] es el tipo si es un callout (`> [!nota]`), en
 * minúsculas. [id] distingue dos citas seguidas.
 */
data class Quote(val id: Int, val callout: String? = null)

/** Dónde está un bloque: dentro de qué citas, de fuera hacia dentro, y en qué nivel de lista (0, en ninguna). */
data class Frame(val quotes: List<Quote> = emptyList(), val level: Int = 0)

enum class Align { Start, Center, End }

/** Un pedazo de la nota que se dibuja a su manera. */
sealed interface Block {
    val frame: Frame

    /** Líneas de texto, también las de listas. Cada línea de la nota es una línea aquí. */
    data class Paragraphs(val rich: RichText, override val frame: Frame) : Block

    data class Heading(val level: Int, val rich: RichText, override val frame: Frame) : Block

    /** La primera línea de un callout: su título o, sin él, su tipo. */
    data class CalloutTitle(val kind: String, val rich: RichText, override val frame: Frame) : Block

    data class Code(val code: String, val language: String, override val frame: Frame) : Block

    /**
     * Una tabla. Todas las filas tienen tantas celdas como [aligns]: las que
     * faltan van vacías, y si una fila trae de más, la tabla se ensancha en vez
     * de esconderlas. Un salto de línea en una celda es un `<br>`.
     */
    data class Table(
        val header: List<RichText>,
        val rows: List<List<RichText>>,
        val aligns: List<Align>,
        override val frame: Frame,
    ) : Block

    /** Una fórmula `$$…$$` en sus propias líneas; [latex] sin los `$$`. */
    data class Math(val latex: String, override val frame: Frame) : Block {
        /** La misma fórmula como texto, para seleccionarla y copiarla con sus `$$`. */
        val rich: RichText get() = "$$$latex$$".let { RichText(it, listOf(MathSpan(0, it.length, latex, display = true))) }

        val span: MathSpan get() = rich.spans.single() as MathSpan
    }

    /**
     * Una imagen del vault; [target] como lo resuelve [VaultFiles.resolve], y
     * [width] el ancho que pide la nota (`![[foto.png|300]]`).
     */
    data class Image(val target: String, val alt: String, val width: Int?, override val frame: Frame) : Block

    data class Rule(override val frame: Frame) : Block
}

/** Un encabezado en el índice de la nota; [block] es su lugar en [NoteDocument.blocks]. */
data class Heading(val level: Int, val text: String, val block: Int)

/** Una nota lista para leer (ver [NoteMarkdown]). */
class NoteDocument(
    val blocks: List<Block>,
    /** El renglón de la nota (desde cero) donde empieza cada bloque. */
    private val firstLines: List<Int> = emptyList(),
    private val lineCount: Int = 0,
    /** El texto de donde salió. */
    val source: String = "",
) {
    /** El renglón que va [fraction] adentro del bloque [block], más o menos: un renglón largo ocupa varios en pantalla. */
    fun line(block: Int, fraction: Float): Int {
        val first = firstLines.getOrNull(block) ?: return 0
        return first + (length(block) * fraction).toInt().coerceIn(0, maxOf(0, length(block) - 1))
    }

    /** El bloque donde está el renglón [line], y qué tan adentro. Lo de [line], al revés. */
    fun place(line: Int): Pair<Int, Float> {
        val block = firstLines.indexOfLast { it <= line }
        if (block < 0) return 0 to 0f
        return block to ((line - firstLines[block]).toFloat() / maxOf(1, length(block))).coerceIn(0f, 1f)
    }

    private fun length(block: Int) = (firstLines.getOrNull(block + 1) ?: lineCount) - firstLines[block]

    /** Los encabezados en orden, sin los de dentro de una cita. */
    val headings: List<Heading> = blocks.mapIndexedNotNull { n, block ->
        if (block is Block.Heading && block.frame.quotes.isEmpty()) Heading(block.level, block.rich.text, n) else null
    }

    /**
     * El encabezado al que lleva un link a esta misma nota, `#Título` o
     * `#Título#Subtítulo`. Solo cuentan las letras y los números, sin mayúsculas
     * ni acentos: Obsidian quita la puntuación y otros escriben `#mi-título`.
     */
    fun heading(anchor: String): Heading? {
        var found: Heading? = null
        var rest = headings
        for (part in anchor.split('#').map(::letters).filter { it.isNotEmpty() }) {
            found = rest.firstOrNull { letters(it.text) == part } ?: return null
            rest = rest.drop(rest.indexOf(found) + 1)
        }
        return found
    }

    private fun letters(s: String) = NoteSearch.fold(TagName.nfc(s)).filter { it.isLetterOrDigit() }

    /** Las fórmulas, para componerlas todas antes de mostrar la nota. */
    val formulas: List<MathSpan> = blocks.flatMap { block ->
        when (block) {
            is Block.Paragraphs -> formulas(block.rich)
            is Block.Heading -> formulas(block.rich)
            is Block.CalloutTitle -> formulas(block.rich)
            is Block.Table -> (block.header + block.rows.flatten()).flatMap(::formulas)
            is Block.Math -> listOf(block.span)
            is Block.Code, is Block.Image, is Block.Rule -> emptyList()
        }
    }

    private fun formulas(rich: RichText) = rich.spans.filterIsInstance<MathSpan>()

    /** Un renglón de texto corrido, sin viñeta, con sus [spans]; [item] si es de una lista. */
    class Line(val text: String, val spans: List<Span>, val item: Boolean)

    /** El texto de la nota renglón a renglón, para el fragmento de las listas y los backlinks. */
    fun lines(): Sequence<Line> = blocks.asSequence().flatMap { block ->
        when (block) {
            is Block.Paragraphs -> lines(block.rich)
            is Block.Heading -> lines(block.rich)
            is Block.CalloutTitle -> lines(block.rich)
            is Block.Code -> verbatim(block.code)
            is Block.Math -> verbatim(block.latex)
            is Block.Table -> (sequenceOf(block.header) + block.rows).map(::row)
            is Block.Image -> verbatim(block.alt)
            is Block.Rule -> emptySequence()
        }
    }

    private fun verbatim(text: String) = text.splitToSequence('\n').map { Line(it, emptyList(), item = false) }

    private fun lines(rich: RichText): Sequence<Line> = sequence {
        val indents = rich.indents.associateBy { it.start }
        // Salen del parser por dónde terminan; ninguno pasa de su línea.
        val spans = rich.spans.sortedBy { it.start }
        var next = 0
        var start = 0
        while (start <= rich.text.length) {
            val end = rich.text.indexOf('\n', start).let { if (it < 0) rich.text.length else it }
            val indent = indents[start]
            val from = if (indent == null || indent.continued) start else minOf(start + indent.marker.length, end)
            val own = ArrayList<Span>()
            while (next < spans.size && spans[next].start < end) {
                val span = spans[next++]
                if (span.start >= from) own += span.at(span.start - from, minOf(span.end, end) - from)
            }
            yield(Line(rich.text.substring(from, end), own, item = indent != null))
            start = end + 1
        }
    }

    private fun row(cells: List<RichText>): Line {
        val text = StringBuilder()
        val spans = ArrayList<Span>()
        for (cell in cells) {
            if (text.isNotEmpty()) text.append(' ')
            val at = text.length
            text.append(cell.text.replace('\n', ' '))
            cell.spans.mapTo(spans) { it.at(it.start + at, it.end + at) }
        }
        return Line(text.toString(), spans, item = false)
    }
}
