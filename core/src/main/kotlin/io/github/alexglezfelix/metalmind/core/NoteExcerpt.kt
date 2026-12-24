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
        val out = StringBuilder()
        var first = true
        var inList = false
        for (line in lines(text, READ_CHARS)) {
            val repeatsTitle = first && words(line.text) == words(TagName.nfc(title))
            first = false
            if (repeatsTitle) continue
            if (out.isNotEmpty()) out.append(if (line.item && inList) " · " else " ")
            out.append(line.text)
            inList = line.item
            if (out.length > MAX_CHARS) break
        }
        return cut(out.toString())
    }

    /** Una línea de la nota como se lee; [item], si es un elemento de lista. */
    internal class Line(val text: String, val item: Boolean)

    /**
     * Las líneas con algo que leer entre los primeros [limit] caracteres del
     * cuerpo de [text], sin frontmatter ni marcas de markdown.
     */
    internal fun lines(text: String, limit: Int): Sequence<Line> =
        NoteMarkdown.parse(head(text, limit)).lines()
            .map { Line(it.text.replace(SPACES, " ").trim(), it.item) }
            .filter { it.text.isNotEmpty() }

    /** El frontmatter y el principio del cuerpo, sin partir una línea si se puede. */
    private fun head(text: String, chars: Int): String {
        val body = Frontmatter.bodyStart(text)
        val limit = body + chars
        if (text.length <= limit) return text
        val newline = text.lastIndexOf('\n', limit)
        return text.substring(0, if (newline > body) newline else whole(text, limit))
    }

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

    private val SPACES = Regex("\\s+")
}
