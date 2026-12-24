package io.github.alexglezfelix.metalmind.core

/**
 * El cuerpo de una nota listo para leer: el markdown de todos los días sin
 * sus marcas, como la vista de lectura de Obsidian, en bloques.
 *
 * - Encabezados, negrita, cursiva, tachado, `==resaltado==`, código en línea
 *   y bloques de código (sin las líneas de ```` ``` ````).
 * - Listas con viñeta, numeradas y de tareas, y citas (también los callouts
 *   `> [!nota]`), anidadas.
 * - Tablas GFM, con las reglas de Metalmind (`metalmind-syntax/src/table`).
 * - `#tag` y `[[link|alias]]` tocables, con las reglas de [TagScanner]; un
 *   `[texto](otra-nota.md)` también abre la nota. `[texto](https://…)`,
 *   `<https://…>` y las URL sueltas abren el navegador.
 * - Comentarios `%% %%` ocultos.
 * - Imágenes del vault (`![[foto.png|300]]`, `![alt](foto.png)`) en su propio
 *   bloque; con más texto en la línea, queda su nombre y la imagen va debajo.
 * - Fórmulas `$…$` y `$$…$$`, con las reglas de Metalmind (`math.rs`), sin tocar
 *   lo de dentro. El HTML queda tal cual.
 *
 * Cada línea del cuerpo es una línea del resultado (salvo las de las vallas
 * de código y los comentarios), sin juntar las de un mismo párrafo. Lo que no
 * cierra o está a medias se queda como texto: nunca falla.
 */
object NoteMarkdown {
    fun parse(text: String): NoteDocument = Parser(text).run()

    private class Fence(val marker: Char, val len: Int, val language: String)

    /** Un elemento de lista abierto: la columna de su viñeta, y la viñeta que se ve. */
    private class Item(val column: Int, val marker: String)

    /** Un tramo donde ya se buscó algo sin encontrarlo: no hace falta volver a recorrerlo. */
    private class Miss(val from: Int, val to: Int) {
        fun covers(from: Int, to: Int) = from >= this.from && to <= this.to
    }

    private class Parser(val src: String) {
        private val blocks = ArrayList<Block>()

        /** El renglón de cada bloque, contado desde el cuerpo; el de ahora y el del texto que se está armando. */
        private val firstLines = ArrayList<Int>()
        private var current = 0
        private var textFrom = 0

        /** El texto que se está armando; [flush] lo vuelve un bloque. */
        private val out = StringBuilder()
        private var spans = ArrayList<Span>()
        private var indents = ArrayList<Indent>()

        /** Cuántas líneas lleva [out], y si sigue a un bloque de texto que se cortó por largo. */
        private var lineCount = 0
        private var joined = false

        /** Los `#tag` y `[[links]]` de [TagScanner], por dónde empiezan en [src]. */
        private val markup: Map<Int, TagScanner.Markup> = TagScanner.markup(src).associateBy { it.start }

        /** Dónde empieza y termina (sin su `\r`) cada línea del cuerpo. */
        private val starts: IntArray
        private val ends: IntArray

        init {
            val at = ArrayList<Int>()
            val to = ArrayList<Int>()
            var i = Frontmatter.bodyStart(src)
            while (i <= src.length) {
                val end = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                at += i
                to += if (end > i && src[end - 1] == '\r') end - 1 else end
                i = end + 1
            }
            starts = at.toIntArray()
            ends = to.toIntArray()
        }

        /** Cuántos renglones hay antes del cuerpo. */
        private val above = src.substring(0, starts[0]).count { it == '\n' }

        /** El renglón de la nota que empieza en [at]. El primero puede empezar antes que el cuerpo, con un BOM. */
        private fun lineOf(at: Int): Int = above + starts.binarySearch(maxOf(at, starts[0]))

        /** Las citas abiertas y, para cada una (y para fuera de todas), sus listas abiertas. */
        private val quotes = ArrayList<Quote>()
        private val lists = arrayListOf(ArrayList<Item>())
        private var quoteIds = 0

        /** Las imágenes de esta línea, y el tramo de [out] con el nombre de cada una. */
        private val images = ArrayList<Pair<Block.Image, IntRange>>()

        /** Un `%%` de esta línea que no cierra en ella. */
        private var commentOpened = false

        /** Dentro de una celda: `<br>` es un salto de línea y `\|` una barra, también en código. */
        private var inCell = false

        fun run(): NoteDocument {
            var i = 0
            while (i < starts.size) i = line(i)
            flush()
            return NoteDocument(blocks, firstLines.map { it + above }, above + starts.size, src)
        }

        // --- Bloques ---

        /** Lee el bloque que empieza en la línea [i] y devuelve la línea que sigue. */
        private fun line(i: Int): Int {
            current = i
            if (out.isEmpty()) textFrom = i
            enterLine(i)
            val to = ends[i]
            val (depth, at) = quotePrefix(starts[i], to)
            enterQuotes(depth)
            val (indent, content) = indentation(at, to)
            if (src.substring(content, to).isBlank()) {
                blankLine()
                return i + 1
            }
            openingFence(content, to)?.let { return code(i, it, depth, indent, listLevel(indent)) }
            mathBlock(i, depth, content, listLevel(indent))?.let { return it }
            if (RULE.matches(src.substring(at, to))) {
                add(Block.Rule(frame()))
                return i + 1
            }
            table(i, depth, indent)?.let { return it }
            itemWithFence(i, depth, at, to)?.let { return it }
            if (!callout(content, to) && !heading(at, to)) textLine(at, to)
            return afterComment(i)
        }

        private fun frame(level: Int = 0) = Frame(quotes.toList(), level)

        /** Cuántas listas abiertas contienen algo con [indent] columnas de sangría. */
        private fun listLevel(indent: Int) = if (indent > 0) lists.last().count { it.column < indent } else 0

        /** Deja abiertas [depth] citas. */
        private fun enterQuotes(depth: Int) {
            if (depth == quotes.size) return
            flush()
            while (quotes.size > depth) {
                quotes.removeAt(quotes.lastIndex)
                lists.removeAt(lists.lastIndex)
            }
            while (quotes.size < depth) {
                quotes += Quote(quoteIds++)
                lists += ArrayList<Item>()
            }
        }

        /** El texto armado hasta aquí, que queda vacío. */
        private fun take(): RichText {
            var end = out.length
            while (end > 0 && out[end - 1] == '\n') end--
            val rich = RichText(out.substring(0, end), spans, indents)
            out.setLength(0)
            spans = ArrayList()
            indents = ArrayList()
            lineCount = 0
            return rich
        }

        /** Cierra el texto que se esté armando, sin las líneas en blanco del final. */
        private fun flush() {
            val rich = take()
            if (rich.text.isNotEmpty()) {
                blocks += Block.Paragraphs(rich, frame())
                firstLines += textFrom
            }
            textFrom = current
            joined = false
        }

        private fun add(block: Block) {
            flush()
            blocks += block
            firstLines += current
        }

        /** Lo que [write] escribe, aparte del texto de alrededor. */
        private inline fun capture(write: () -> Unit): RichText {
            flush()
            write()
            // En un título o en una celda queda su nombre.
            images.clear()
            return take()
        }

        /** Las líneas en blanco entre textos se ven; junto a otro bloque basta con su separación. */
        private fun blankLine() {
            if (out.isEmpty() && !joined) return
            out.append('\n')
            lineCount++
        }

        private fun code(i: Int, fence: Fence, depth: Int, indent: Int, level: Int): Int {
            val lines = ArrayList<String>()
            var closed = false
            var j = i + 1
            while (j < starts.size && !closed) {
                // Solo las citas del bloque: otro `>` es del código. Una cita que
                // se acaba cierra también el bloque que estaba en ella.
                val (inside, at) = quotePrefix(starts[j], ends[j], depth)
                if (inside < depth) break
                val text = src.substring(skipColumns(at, ends[j], indent), ends[j])
                closed = closes(fence, text)
                if (!closed) lines += text
                j++
            }
            if (!closed) while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.lastIndex)
            if (lines.isNotEmpty()) add(Block.Code(lines.joinToString("\n"), fence.language, frame(level)))
            return j
        }

        /** `- ````: un elemento de lista que empieza con un bloque de código. */
        private fun itemWithFence(i: Int, depth: Int, at: Int, to: Int): Int? {
            val item = LIST_ITEM.matchAt(src.substring(at, to), 0) ?: return null
            val content = at + item.range.last + 1
            val fence = openingFence(content, to) ?: return null
            textLine(at, content)
            return code(i, fence, depth, content - at, lists.last().size)
        }

        /** Un `$$` que ya no cierra de aquí al final de la nota. */
        private var mathUnclosed = false

        /**
         * `$$…$$` en sus propias líneas, o `null`. Sin cierre no es una fórmula: un
         * `$$` suelto no se lleva el resto de la nota.
         */
        private fun mathBlock(i: Int, depth: Int, content: Int, level: Int): Int? {
            if (!src.startsWith("$$", content)) return null
            val latex = StringBuilder()
            var from = content + 2
            var j = i
            while (true) {
                val close = displayClose(from, ends[j])
                if (close >= 0) {
                    val (_, rest) = indentation(close + 2, ends[j])
                    // `$$x$$ y más texto` es una línea de texto con una fórmula.
                    if (j == i && rest < ends[j]) return null
                    latex.append(src, from, close)
                    if (latex.isBlank()) return null
                    add(Block.Math(latex.trim().toString(), frame(level)))
                    enterLine(j)
                    if (rest < ends[j]) textLine(rest, ends[j])
                    return afterComment(j)
                }
                if (mathUnclosed) return null
                latex.append(src, from, ends[j]).append('\n')
                j++
                if (j >= starts.size) {
                    mathUnclosed = depth == 0
                    return null
                }
                val (inside, at) = quotePrefix(starts[j], ends[j], depth)
                if (inside < depth) return null
                from = at
            }
        }

        private fun callout(from: Int, to: Int): Boolean {
            if (quotes.isEmpty() || src[from] != '[') return false
            val m = CALLOUT.matchAt(src.substring(from, to), 0) ?: return false
            val kind = m.groupValues[1].substringBefore('|').trim()
            val title = m.groups[2]!!
            val rich = capture {
                if (title.value.isBlank()) {
                    out.append(kind.replaceFirstChar { it.uppercase() })
                } else {
                    inline(from + title.range.first, from + title.range.last + 1)
                }
            }
            // Aunque siga a otra línea de la cita, empieza una nueva.
            quotes[quotes.lastIndex] = Quote(quoteIds++, kind.lowercase())
            lists.last().clear()
            add(Block.CalloutTitle(kind.lowercase(), rich, frame()))
            return true
        }

        private fun heading(from: Int, to: Int): Boolean {
            val line = src.substring(from, to)
            val m = HEADING.matchAt(line, 0) ?: return false
            val content = m.range.last + 1
            // Los `#` del final (`## Título ##`) no se muestran.
            val end = CLOSING_HASHES.find(line, content)?.range?.first ?: line.length
            val rich = capture { inline(from + content, from + end) }
            lists.last().clear()
            if (rich.text.isNotBlank()) add(Block.Heading(m.groupValues[1].length, rich, frame()))
            return true
        }

        /** Una línea de texto o de lista, desde donde terminan sus `>`. */
        private fun textLine(from: Int, to: Int) {
            // Un texto larguísimo va en varios bloques: solo se dibujan los que se ven.
            if ((lineCount >= CHUNK_LINES || out.length >= CHUNK_CHARS) && !out.endsWith("\n\n")) {
                flush()
                joined = true
            }
            val lineStart = out.length
            val line = src.substring(from, to)
            if (line.trimStart().startsWith("|")) {
                raw(from, to)
                styled(lineStart, out.length, TextStyle.Raw)
                endLine()
                return
            }
            val open = lists.last()
            var indent: Indent? = null
            var at = from
            var done = false
            val item = LIST_ITEM.matchAt(line, 0)
            if (item != null) {
                val column = columns(item.groupValues[1])
                while (open.isNotEmpty() && open.last().column >= column) open.removeAt(open.lastIndex)
                val bullet = item.groupValues[2]
                val task = item.groupValues[3]
                val marker = when {
                    task.isNotEmpty() -> if (task[1] == ' ') "☐ " else "☑ "
                    bullet[0].isDigit() -> "$bullet "
                    open.size % 2 == 0 -> "• "
                    else -> "◦ "
                }
                open += Item(column, marker)
                done = marker == "☑ "
                out.append(marker)
                styled(lineStart, out.length, TextStyle.Marker)
                if (task.isNotEmpty()) {
                    val mark = from + item.groups[3]!!.range.first + 1
                    val begins = src.lastIndexOf('\n', mark - 1) + 1
                    spans += TaskBox(lineStart, lineStart + 1, done, lineOf(begins), mark - begins)
                }
                indent = Indent(lineStart, 0, open.size, marker)
                at = from + item.range.last + 1
            } else {
                val (column, content) = indentation(from, to)
                // Con sangría sigue el elemento que la contiene; sin ella, termina las listas.
                while (open.isNotEmpty() && open.last().column >= column) open.removeAt(open.lastIndex)
                if (open.isNotEmpty()) {
                    indent = Indent(lineStart, 0, open.size, open.last().marker, continued = true)
                    at = content
                }
            }
            val textStart = out.length
            images.clear()
            inline(at, to)
            if (done) styled(textStart, out.length, TextStyle.Done)
            if (onlyImages(lineStart)) {
                // Tampoco si no había más que un comentario.
                out.setLength(lineStart)
                spans.removeAll { it.start >= lineStart }
            } else {
                if (indent != null) indents += indent.copy(end = out.length)
                endLine()
            }
            if (images.isEmpty()) return
            val found = images.map { (image, _) -> image.copy(frame = frame(indent?.level ?: 0)) }
            images.clear()
            found.forEach(::add)
        }

        /** Si lo escrito desde [from] no dice nada aparte de los nombres de sus imágenes. */
        private fun onlyImages(from: Int): Boolean {
            var at = from
            for ((_, name) in images) {
                if (out.substring(at, name.first).isNotBlank()) return false
                at = name.last + 1
            }
            return out.substring(at).isBlank()
        }

        /** Una imagen en la línea: se ve [alt], o el nombre del archivo, y la imagen va aparte. */
        private fun image(target: String, alt: String) {
            // `![[foto.png|300]]`, `|300x200` o `|texto|300`: el último número es el ancho.
            val size = IMAGE_WIDTH.find(alt)
            val name = (if (size == null) alt else alt.substring(0, size.range.first)).trim().ifEmpty { target.substringAfterLast('/') }
            val s = out.length
            out.append(name)
            styled(s, out.length, TextStyle.Italic)
            val width = size?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
            images += Block.Image(target, name, width, frame()) to (s until out.length)
        }

        private fun endLine() {
            out.append('\n')
            lineCount++
        }

        /** La línea tras [i], saltando el comentario `%%` que haya quedado abierto en ella. */
        private fun afterComment(i: Int): Int {
            var at = i + 1
            while (commentOpened) {
                var close = -1
                while (at < starts.size && close < 0) {
                    close = indexOf("%%", starts[at], ends[at])
                    if (close < 0) at++
                }
                commentOpened = false
                if (close < 0) return starts.size
                // Lo que sigue al cierre se ve, como texto.
                enterLine(at)
                val (_, rest) = indentation(close + 2, ends[at])
                if (rest < ends[at]) textLine(rest, ends[at])
                at++
            }
            return at
        }

        // --- Tablas ---

        /** Una fila: dónde está cada celda, sin los espacios de los lados. */
        private class Row(val quotes: Int, val from: IntArray, val to: IntArray) {
            val size get() = from.size
        }

        /**
         * La tabla que empieza en la línea [i]: un encabezado, la separadora
         * (`|---|`) con tantas celdas como él, y las filas que sigan mientras
         * tengan algún `|`, estén en la misma cita y no empiecen otro bloque.
         */
        private fun table(i: Int, depth: Int, indent: Int): Int? {
            // La separadora primero: es lo que casi ninguna línea tiene debajo.
            if (i + 1 >= starts.size || !SEPARATOR_CHARS.matches(src.substring(starts[i + 1], ends[i + 1]))) return null
            val separator = row(i + 1)?.takeIf { it.quotes == depth } ?: return null
            var aligns = (0 until separator.size).map { align(separator.from[it], separator.to[it]) ?: return null }
            enterLine(i)
            val header = row(i)?.takeIf { it.size == separator.size } ?: return null

            val level = listLevel(indent)
            if (indent == 0) lists.last().clear()
            val head = cells(header)
            val rows = ArrayList<List<RichText>>()
            var j = i + 2
            while (j < starts.size) {
                enterLine(j)
                val row = row(j)?.takeIf { it.quotes == depth } ?: break
                rows += cells(row)
                j++
            }
            val width = maxOf(head.size, rows.maxOfOrNull { it.size } ?: 0)
            aligns = aligns + List(width - aligns.size) { Align.Start }
            fun full(cells: List<RichText>) = cells + List(width - cells.size) { RichText("") }
            add(Block.Table(full(head), rows.map(::full), aligns, frame(level)))
            // Un `%%` sin cerrar en la última fila sigue debajo.
            return afterComment(j - 1)
        }

        private fun cells(row: Row): List<RichText> = List(row.size) { n ->
            capture {
                commentOpened = false
                inCell = true
                inline(row.from[n], row.to[n])
                inCell = false
            }
        }

        private fun align(from: Int, to: Int): Align? {
            val m = ALIGN.matchEntire(src.substring(from, to)) ?: return null
            val left = m.groupValues[1].isNotEmpty()
            val right = m.groupValues[2].isNotEmpty()
            return if (right) (if (left) Align.Center else Align.End) else Align.Start
        }

        /** La línea [i] partida en celdas, o `null` si no tiene ningún `|` que las separe o empieza otro bloque. */
        private fun row(i: Int): Row? {
            val (depth, at) = quotePrefix(starts[i], ends[i])
            val (_, start) = indentation(at, ends[i])
            var end = ends[i]
            while (end > start && isBlank(src[end - 1])) end--
            if (indexOf("|", start, end) < 0 || openingFence(start, end) != null) return null
            val line = src.substring(at, end)
            if (HEADING.matchAt(line, 0) != null || LIST_ITEM.matchAt(line, 0) != null) return null
            val pipes = pipes(start, end)
            if (pipes.isEmpty()) return null
            // Los `|` de los bordes no separan nada.
            val leading = pipes.first() == start
            val trailing = pipes.last() == end - 1 && !(leading && pipes.size == 1)
            val from = pipes.mapTo(ArrayList()) { it + 1 }
            val to = ArrayList(pipes)
            if (leading) to.removeAt(0) else from.add(0, start)
            if (trailing) from.removeAt(from.lastIndex) else to += end
            for (n in from.indices) {
                while (from[n] < to[n] && isBlank(src[from[n]])) from[n]++
                while (to[n] > from[n] && isBlank(src[to[n] - 1])) to[n]--
            }
            return Row(depth, from.toIntArray(), to.toIntArray())
        }

        /** Los `|` que separan celdas: los escapados y los de código, fórmulas y `[[links|alias]]` no. */
        private fun pipes(from: Int, to: Int): List<Int> {
            val found = ArrayList<Int>()
            var at = from
            while (at < to) {
                val link = markup[at]
                when {
                    link is TagScanner.Link && link.end <= to -> at = link.end
                    src[at] == '|' -> found += at++
                    src[at] == '\\' -> at += 2
                    src[at] == '`' -> at = codeEnd(at, to)
                    src[at] == '$' -> at = mathEnd(at, to) ?: (at + 1)
                    else -> at++
                }
            }
            return found
        }

        // --- Principio de línea ---

        /** Cuántos `>` abren la línea, hasta [max], y dónde sigue. */
        private fun quotePrefix(from: Int, to: Int, max: Int = MAX_QUOTES): Pair<Int, Int> {
            var at = from
            var depth = 0
            while (depth < max) {
                var i = at
                while (i < to && i - at < 4 && src[i] == ' ') i++
                if (i >= to || src[i] != '>') break
                depth++
                at = i + 1
                if (at < to && src[at] == ' ') at++
            }
            return depth to at
        }

        /** Las columnas de espacio al principio (un tab cuenta 4), y dónde termina. */
        private fun indentation(from: Int, to: Int): Pair<Int, Int> {
            var i = from
            while (i < to && isBlank(src[i])) i++
            return columns(src.substring(from, i)) to i
        }

        private fun columns(blanks: String) = blanks.sumOf { c -> if (c == '\t') TAB else 1 }

        /** Salta hasta [cols] columnas de espacio. */
        private fun skipColumns(from: Int, to: Int, cols: Int): Int {
            var left = cols
            var i = from
            while (i < to && left > 0 && isBlank(src[i])) {
                left -= if (src[i] == '\t') TAB else 1
                i++
            }
            return i
        }

        private fun openingFence(from: Int, to: Int): Fence? {
            if (from >= to) return null
            val c = src[from]
            if (c != '`' && c != '~') return null
            var end = from
            while (end < to && src[end] == c) end++
            if (end - from < 3) return null
            val info = src.substring(end, to).trim()
            if (c == '`' && '`' in info) return null
            return Fence(c, end - from, info.takeWhile { !it.isWhitespace() && it != '{' })
        }

        private fun closes(open: Fence, line: String): Boolean {
            val t = line.trim()
            return t.length >= open.len && t.all { it == open.marker }
        }

        // --- Texto en línea ---

        /** El texto tal cual, con los tags y links tocables pero sin quitarles nada. */
        private fun raw(from: Int, to: Int) {
            var i = from
            while (i < to) {
                val m = markup[i]
                if (m != null && m.end <= to) {
                    val s = out.length
                    out.append(src, i, m.end)
                    spans += markupSpan(m, s, out.length)
                    i = m.end
                } else {
                    out.append(src[i])
                    i++
                }
            }
        }

        private fun markupSpan(m: TagScanner.Markup, start: Int, end: Int): Span = when (m) {
            is TagScanner.Tag -> TagSpan(start, end, m.name)
            is TagScanner.Link -> NoteLink(start, end, m.target)
        }

        /** Cuántos `inline` hay abiertos uno dentro de otro (énfasis y links anidados). */
        private var nesting = 0

        /**
         * El texto de [from] a [to] sin las marcas en línea. Pasados
         * [MAX_NESTING] niveles, tal cual: miles de `[` seguidos agotaban la pila.
         */
        private fun inline(from: Int, to: Int) {
            if (nesting >= MAX_NESTING) {
                out.append(src, from, to)
                return
            }
            nesting++
            try {
                var i = from
                while (i < to) i = inlineStep(i, to)
            } finally {
                nesting--
            }
        }

        private fun inlineStep(i: Int, to: Int): Int {
            val c = src[i]
            val next = if (i + 1 < to) src[i + 1] else null
            markup[i]?.let { m ->
                if (m.end <= to) {
                    if (c == '!' && m is TagScanner.Link && VaultFiles.isImage(m.target)) {
                        val inner = src.substring(i + 3, m.end - 2)
                        image(m.target.trim(), inner.substringAfter('|', ""))
                        return m.end
                    }
                    val s = out.length
                    when (m) {
                        is TagScanner.Tag -> out.append(src, i, m.end)
                        is TagScanner.Link -> out.append(wikilinkLabel(i, m))
                    }
                    spans += markupSpan(m, s, out.length)
                    return m.end
                }
            }
            when {
                c == '\\' && next != null && isAsciiPunctuation(next) -> {
                    out.append(next)
                    return i + 2
                }
                c == '`' -> return codeSpan(i, to)
                c == '%' && next == '%' -> {
                    val close = indexOf("%%", i + 2, to)
                    if (close >= 0) return close + 2
                    // Sigue en las líneas de abajo.
                    commentOpened = true
                    return to
                }
                c == '$' -> return math(i, to)
                c == '<' -> (lineBreak(i, to) ?: autolink(i, to))?.let { return it }
                c == '!' && next == '[' -> markdownLink(i + 1, to, image = true)?.let { return it }
                c == '[' -> markdownLink(i, to, image = false)?.let { return it }
                c == 'h' || c == 'H' -> bareUrl(i, to)?.let { return it }
                c == '*' || c == '_' || c == '~' || c == '=' -> emphasis(i, to)?.let { return it }
            }
            out.append(c)
            return i + 1
        }

        /** Una fórmula en la línea; un `$` que no abre ninguna es texto. */
        private fun math(at: Int, to: Int): Int {
            // Un `$$` sin pareja no abre una en línea con su segundo `$`.
            val display = at + 1 < to && src[at + 1] == '$'
            val marks = if (display) 2 else 1
            val end = mathEnd(at, to)
            val s = out.length
            out.append(src, at, end ?: (at + marks))
            if (end == null) return at + marks
            val latex = src.substring(at + marks, end - marks).trim()
            if (latex.isNotEmpty()) spans += MathSpan(s, out.length, latex, display)
            return end
        }

        /**
         * Dónde termina la fórmula que abre el `$` de [at], con las reglas de
         * Metalmind (`math.rs`): `$$…$$`, o `$…$` sin espacio tras el que abre
         * ni antes del que cierra, que no cierra con `$` y un dígito (`$5 y $10`
         * son precios).
         */
        private fun mathEnd(at: Int, to: Int): Int? {
            if (at + 1 < to && src[at + 1] == '$') {
                val close = remember("$$", at, to) { displayClose(at + 2, to).takeIf { it >= 0 } }
                return if (close == null) null else close + 2
            }
            val content = at + 1
            if (content >= to || src[content].isWhitespace()) return null
            val close = dollars.firstOrNull { it > content } ?: return null
            return if (close < to) close + 1 else null
        }

        /** El primer `$$` sin escapar entre [from] y [to], o -1. */
        private fun displayClose(from: Int, to: Int): Int {
            var i = from
            while (i + 1 < to) {
                when {
                    isEscape(i) -> i += 2
                    src[i] == '$' && src[i + 1] == '$' -> return i
                    else -> i++
                }
            }
            return -1
        }

        // Lo que se busca más de una vez en la misma línea se indexa al entrar
        // en ella: sin esto, una línea de miles de `$` o `[` sería cuadrática.

        /** Los `$` de la línea que pueden cerrar una fórmula. */
        private var dollars: List<Int> = emptyList()

        /** Dónde cierra cada `[` y cada `(` de la línea. */
        private val pairs = HashMap<Int, Int>()
        private val misses = HashMap<String, Miss>()

        private fun enterLine(i: Int) {
            misses.clear()
            pairs.clear()
            dollars = emptyList()
            val from = starts[i]
            val to = ends[i]
            if (indexOf("$", from, to) >= 0) dollars = closingDollars(from, to)
            if (indexOf("[", from, to) >= 0) matchPairs(from, to)
        }

        private fun closingDollars(from: Int, to: Int): List<Int> {
            val found = ArrayList<Int>()
            var i = from
            while (i < to) {
                if (isEscape(i)) {
                    i += 2
                    continue
                }
                val closes = src[i] == '$' && i > from && !src[i - 1].isWhitespace() &&
                    !(i + 1 < src.length && src[i + 1] in '0'..'9') && !isCurrency(i, from, to)
                if (closes) found += i
                i++
            }
            return found
        }

        /**
         * El `$` de `US$ 5`: el de una moneda con su cantidad detrás. En Metalmind
         * cierra una fórmula (`$30, o US$ 5`), pero ahí nunca la hay.
         */
        private fun isCurrency(at: Int, from: Int, to: Int): Boolean {
            if (at + 2 >= to || src[at + 1] != ' ' || src[at + 2] !in '0'..'9') return false
            val code = at - 2
            return code >= from && src.substring(code, at) in CURRENCIES &&
                (code == from || src[code - 1].isWhitespace() || src[code - 1] == '(')
        }

        private fun matchPairs(from: Int, to: Int) {
            val brackets = ArrayList<Int>()
            val parens = ArrayList<Int>()
            var i = from
            while (i < to) {
                when (src[i]) {
                    '\\' -> i++
                    '[' -> brackets += i
                    '(' -> parens += i
                    ']' -> if (brackets.isNotEmpty()) pairs[brackets.removeAt(brackets.lastIndex)] = i
                    ')' -> if (parens.isNotEmpty()) pairs[parens.removeAt(parens.lastIndex)] = i
                }
                i++
            }
        }

        /** Lo que da [search] entre [from] y [to], sin repetirla donde ya dio `null`. */
        private inline fun remember(what: String, from: Int, to: Int, search: () -> Int?): Int? {
            if (misses[what]?.covers(from, to) == true) return null
            return search().also { if (it == null) misses[what] = Miss(from, to) }
        }

        /** Lo que se ve de `[[destino|alias]]`: el alias o, sin él, el destino. */
        private fun wikilinkLabel(at: Int, m: TagScanner.Link): String {
            val open = src.indexOf("[[", at)
            val inner = src.substring(open + 2, m.end - 2)
            val bar = inner.indexOf('|')
            return if (bar >= 0 && inner.substring(bar + 1).isNotBlank()) inner.substring(bar + 1) else m.target
        }

        /** Dónde termina el código que abre en [at], o los backticks si no cierra en la línea. */
        private fun codeEnd(at: Int, to: Int): Int {
            val n = run(at, to, '`')
            val close = remember("`$n", at + n, to) {
                var i = at + n
                var found: Int? = null
                while (i < to && found == null) {
                    val m = run(i, to, '`')
                    if (m == n) found = i
                    i += maxOf(m, 1)
                }
                found
            }
            return if (close == null) at + n else close + n
        }

        /** `` `código` ``: tantos backticks al cerrar como al abrir, en la misma línea. */
        private fun codeSpan(at: Int, to: Int): Int {
            val n = run(at, to, '`')
            val end = codeEnd(at, to)
            if (end == at + n) {
                // Sin cierre: los backticks son texto.
                out.append(src, at, end)
                return end
            }
            var content = src.substring(at + n, end - n)
            if (content.length >= 2 && content.startsWith(' ') && content.endsWith(' ') && content.isNotBlank()) {
                content = content.substring(1, content.length - 1)
            }
            val s = out.length
            out.append(if (inCell) content.replace("\\|", "|") else content)
            styled(s, out.length, TextStyle.Code)
            return end
        }

        private fun lineBreak(at: Int, to: Int): Int? {
            if (!inCell) return null
            val m = LINE_BREAK.matchAt(src.substring(at, minOf(at + 8, to)), 0) ?: return null
            out.append('\n')
            return at + m.value.length
        }

        /** `<https://…>` o `<correo@dominio>`. */
        private fun autolink(at: Int, to: Int): Int? {
            val close = remember(">", at, to) { indexOf(">", at, to).takeIf { it >= 0 } } ?: return null
            val inner = src.substring(at + 1, close)
            val url = when {
                SCHEME.matchAt(inner, 0) != null && inner.none { it.isWhitespace() || it == '<' } -> inner
                EMAIL.matches(inner) -> "mailto:$inner"
                else -> return null
            }
            val s = out.length
            out.append(inner)
            spans += WebLink(s, out.length, url)
            return close + 1
        }

        /** Una URL `http(s)://` suelta, sin la puntuación del final. */
        private fun bareUrl(at: Int, to: Int): Int? {
            if (!src.startsWith("http", at, ignoreCase = true)) return null
            if (at > 0 && (src[at - 1].isLetterOrDigit() || src[at - 1] == '/')) return null
            val m = BARE_URL.matchAt(src.substring(at, to), 0) ?: return null
            var url = m.value
            while (url.isNotEmpty() && url.last() in ".,;:!?*_~'\"") url = url.dropLast(1)
            // Un `)` del final es de la URL solo si abre uno dentro (Wikipedia).
            while (url.endsWith(")") && url.count { it == '(' } < url.count { it == ')' }) url = url.dropLast(1)
            if (url.length <= url.indexOf("://") + 3) return null
            val s = out.length
            out.append(url)
            spans += WebLink(s, out.length, url)
            return at + url.length
        }

        /**
         * `[texto](destino)` y `![alt](destino)`. Un destino relativo que no es
         * una URL es otra nota del vault (`otra.md`, `carpeta/otra.md`).
         */
        private fun markdownLink(open: Int, to: Int, image: Boolean): Int? {
            val labelClose = pairs[open] ?: return null
            if (labelClose + 1 >= to || src[labelClose + 1] != '(') return null
            val parenClose = pairs[labelClose + 1]?.takeIf { it < to } ?: return null
            val inside = src.substring(labelClose + 2, parenClose).trim()
            val destination = if (inside.startsWith("<")) {
                inside.substringAfter('<').substringBefore('>')
            } else {
                // Tras el destino solo puede ir un título: `(destino "título")`.
                val title = inside.substringAfter(' ', "").trimStart()
                if (title.isNotEmpty() && title[0] !in "\"'(") return null
                inside.substringBefore(' ')
            }
            if (image && SCHEME.matchAt(destination, 0) == null) {
                val target = percentDecoded(destination.substringBefore('#').substringBefore('?'))
                if (VaultFiles.isImage(target)) {
                    image(target, src.substring(open + 1, labelClose))
                    return parenClose + 1
                }
            }
            val s = out.length
            if (image) {
                val alt = src.substring(open + 1, labelClose)
                out.append(alt.ifBlank { destination.substringAfterLast('/') })
                styled(s, out.length, TextStyle.Italic)
            } else {
                val before = spans.size
                inline(open + 1, labelClose)
                // El link entero lleva al destino: una URL dentro del texto no cuenta aparte.
                spans.subList(before, spans.size).removeAll { it !is Styled && it !is MathSpan }
            }
            if (out.length > s) {
                when {
                    SCHEME.matchAt(destination, 0) != null -> if (!destination.startsWith("data:")) spans += WebLink(s, out.length, destination)
                    // A un título de esta misma nota.
                    destination.startsWith("#") && destination.length > 1 && !image ->
                        spans += NoteLink(s, out.length, percentDecoded(destination))
                    destination.isNotEmpty() && !image ->
                        noteTarget(destination)?.let { spans += NoteLink(s, out.length, it) }
                }
            }
            return parenClose + 1
        }

        /** `carpeta/Otra%20nota.md#sección` → `carpeta/Otra nota`. */
        private fun noteTarget(destination: String): String? {
            val path = destination.substringBefore('#').substringBefore('?')
            // Sin `../`: la nota se busca por su nombre o el final de su ruta.
            var target = percentDecoded(path)
            while (true) {
                val shorter = target.removePrefix("./").removePrefix("../").removePrefix("/")
                if (shorter == target) break
                target = shorter
            }
            return target.ifBlank { null }
        }

        private fun percentDecoded(path: String): String = try {
            java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            path
        }

        /**
         * `*cursiva*`, `**negrita**`, `***las dos***` (también con `_`),
         * `~~tachado~~` y `==resaltado==`. Cierra con una tira igual en el
         * mismo tramo; `_` no abre ni cierra a media palabra.
         */
        private fun emphasis(at: Int, to: Int): Int? {
            val c = src[at]
            val n = run(at, to, c)
            val styles = when (c) {
                '~', '=' -> if (n == 2) listOf(if (c == '~') TextStyle.Strike else TextStyle.Highlight) else null
                else -> when (n) {
                    1 -> listOf(TextStyle.Italic)
                    2 -> listOf(TextStyle.Bold)
                    3 -> listOf(TextStyle.Bold, TextStyle.Italic)
                    else -> null
                }
            }
            val after = at + n
            if (styles == null) {
                // La tira entera es texto: mirarla desde cada carácter no abre nada.
                out.append(src, at, after)
                return after
            }
            if (after >= to || src[after].isWhitespace()) return null
            if (c == '_' && at > 0 && src[at - 1].isLetterOrDigit()) return null
            val close = remember("$c$n", after, to) { closer(after, to, c, n) } ?: return null
            val s = out.length
            inline(after, close)
            for (style in styles) styled(s, out.length, style)
            return close + n
        }

        /** Dónde está la tira de [n] veces [c] que cierra, saltando código, tags y links. */
        private fun closer(from: Int, to: Int, c: Char, n: Int): Int? {
            var i = from
            while (i < to) {
                val ch = src[i]
                val m = markup[i]
                when {
                    m != null && m.end <= to -> i = m.end
                    ch == '\\' -> i += 2
                    ch == '`' -> i = codeEnd(i, to)
                    ch == c -> {
                        val k = run(i, to, c)
                        val closes = k == n && i > from && !src[i - 1].isWhitespace() &&
                            !(c == '_' && i + k < to && src[i + k].isLetterOrDigit())
                        if (closes) return i
                        i += k
                    }
                    else -> i++
                }
            }
            return null
        }

        // --- Utilidades ---

        /** Cuántos [c] seguidos hay en [at]. */
        private fun run(at: Int, to: Int, c: Char): Int {
            var n = 0
            while (at + n < to && src[at + n] == c) n++
            return n
        }

        /** Dónde está [what] entero entre [from] y [to], o -1: `indexOf` seguiría hasta el final de la nota. */
        private fun indexOf(what: String, from: Int, to: Int): Int {
            for (i in from..to - what.length) if (src.startsWith(what, i)) return i
            return -1
        }

        private fun isEscape(i: Int) = src[i] == '\\' && i + 1 < src.length && isAsciiPunctuation(src[i + 1])

        private fun styled(start: Int, end: Int, style: TextStyle) {
            if (end > start) spans += Styled(start, end, style)
        }
    }

    /** Países cuya moneda se escribe con `$` detrás: `US$ 5`, `MX$ 100`. */
    private val CURRENCIES = setOf("US", "MX", "CA", "AU", "NZ", "HK", "AR", "CL", "CO")

    private const val TAB = 4
    private const val MAX_NESTING = 32

    /** Más citas que esto, una dentro de otra, ya no caben en un teléfono: los `>` que sobran son texto. */
    private const val MAX_QUOTES = 8

    /** Cuánto texto va en un bloque, a menos que una línea sola pase de ahí. */
    private const val CHUNK_LINES = 40
    private const val CHUNK_CHARS = 4000

    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \\t]+|$)")
    private val CLOSING_HASHES = Regex("[ \\t]+#+[ \\t]*$")
    private val RULE = Regex("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")

    /** Sangría, viñeta y casilla: marcada con lo que sea que no es un espacio, como en Obsidian. */
    private val LIST_ITEM =
        Regex("^([ \\t]*)([-*+]|\\d{1,9}[.)])(?:[ \\t]+|$)(\\[(?:[^\\]\\uD800-\\uDFFF]|[\\uD800-\\uDBFF][\\uDC00-\\uDFFF])\\](?:[ \\t]+|$))?")
    private val CALLOUT = Regex("^\\[!([^\\]]+)\\][+-]?[ \\t]*(.*)$")
    private val SEPARATOR_CHARS = Regex("^(?=.*-)(?=.*\\|)[-:| \\t>]+$")
    private val ALIGN = Regex("(:?)-+(:?)")
    private val LINE_BREAK = Regex("^<br[ \\t]*/?>", RegexOption.IGNORE_CASE)
    private val IMAGE_WIDTH = Regex("(?:^|\\|)[ \\t]*(\\d{1,5})(?:x\\d{1,5})?[ \\t]*$")
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]{1,31}:(?://)?[^\\s]")
    private val EMAIL = Regex("^[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+$")
    private val BARE_URL = Regex("^https?://[^\\s<>\\[\\]]+", RegexOption.IGNORE_CASE)

    private fun isBlank(c: Char) = c == ' ' || c == '\t'

    private fun isAsciiPunctuation(c: Char) = c in '!'..'/' || c in ':'..'@' || c in '['..'`' || c in '{'..'~'
}
