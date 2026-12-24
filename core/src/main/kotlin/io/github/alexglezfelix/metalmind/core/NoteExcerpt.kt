package io.github.alexglezfelix.metalmind.core

/**
 * El fragmento de una nota en las listas: el principio de su texto en una
 * línea, como se lee (ver [NoteMarkdown]), sin frontmatter ni marcas.
 */
object NoteExcerpt {
    const val MAX_CHARS = 200

    /** Cuánto del cuerpo se mira: de sobra para [MAX_CHARS], y una nota enorme no cuesta más. */
    private const val READ_CHARS = 2000

    /**
     * El fragmento de [text]. La primera línea se salta si solo repite
     * [title]: el nombre de una captura sale de ahí. Vacío si no hay nada más
     * que leer.
     */
    fun of(text: String, title: String): String {
        val note = NoteMarkdown.render(head(text))
        val levels = note.indents.associate { it.start to it.level }
        // Las viñetas, las rayas y las barras de las tablas no son texto.
        val hidden = note.spans.filter { it is NoteMarkdown.Styled && it.style in MARKS }
        val tables = note.spans.filter { it is NoteMarkdown.Styled && it.style == NoteMarkdown.Style.Table }

        val out = StringBuilder()
        var first = true
        var inList = false
        var start = 0
        for (line in note.text.split('\n')) {
            val end = start + line.length
            val visible = StringBuilder()
            var at = start
            for (mark in hidden.filter { it.start in start until end }) {
                visible.append(note.text, at, mark.start)
                at = mark.end
            }
            visible.append(note.text, at, end)
            var content = visible.toString()
            if (tables.any { it.start in start until end }) content = tableText(content)
            content = content.replace(SPACES, " ").trim()

            val item = (levels[start] ?: 0) > 0
            start = end + 1
            if (content.isEmpty()) continue
            val repeatsTitle = first && words(content) == words(TagName.nfc(title))
            first = false
            if (repeatsTitle) continue
            if (out.isNotEmpty()) out.append(if (item && inList) " · " else " ")
            out.append(content)
            inList = item
            if (out.length > MAX_CHARS) break
        }
        return cut(out.toString())
    }

    /** El frontmatter y el principio del cuerpo, sin partir una línea si se puede. */
    private fun head(text: String): String {
        val body = Frontmatter.bodyStart(text)
        val limit = body + READ_CHARS
        if (text.length <= limit) return text
        val newline = text.lastIndexOf('\n', limit)
        return text.substring(0, if (newline > body) newline else whole(text, limit))
    }

    /** Una fila de tabla sin sus barras; la que solo separa el encabezado, vacía. */
    private fun tableText(row: String): String =
        if (row.all { it in "|-: \t" }) "" else row.replace('|', ' ')

    private fun cut(text: String): String {
        if (text.length <= MAX_CHARS) return text
        val end = whole(text, MAX_CHARS)
        val space = text.lastIndexOf(' ', end)
        return text.substring(0, if (space > end / 2) space else end).trimEnd() + "…"
    }

    /** [at], o uno menos si partiría un emoji en dos. */
    private fun whole(text: String, at: Int) = if (text[at].isLowSurrogate()) at - 1 else at

    /** Para comparar una línea con un título, que lleva `-` en vez de espacios y puntuación. */
    private fun words(s: String) = NoteSearch.fold(s).filter { it.isLetterOrDigit() }.ifEmpty { s }

    private val MARKS = setOf(NoteMarkdown.Style.Marker, NoteMarkdown.Style.Rule)
    private val SPACES = Regex("\\s+")
}
