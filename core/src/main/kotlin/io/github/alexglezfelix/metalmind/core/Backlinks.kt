package io.github.alexglezfelix.metalmind.core

/** Un renglón que enlaza a la nota, como se lee, y dónde están los links en él. */
data class BacklinkLine(val text: String, val links: List<IntRange>) {
    companion object {
        private const val MAX_CHARS = 180

        /** Cuánto se deja antes del primer link en un renglón largo. */
        private const val BEFORE = 60

        /** El renglón, o lo que rodea al primero de sus [links] si es larguísimo. */
        fun of(text: String, links: List<IntRange>): BacklinkLine {
            if (text.length <= MAX_CHARS) return BacklinkLine(text, links)
            var from = maxOf(0, minOf(links.first().first - BEFORE, text.length - MAX_CHARS))
            if (from > 0) {
                // Desde el principio de una palabra, si hay una antes del link.
                val word = text.indexOf(' ', from) + 1
                if (word in 1..links.first().first) from = word else if (text[from].isLowSurrogate()) from--
            }
            var to = minOf(text.length, from + MAX_CHARS)
            if (to < text.length && text[to].isLowSurrogate()) to--
            val before = if (from > 0) "…" else ""
            val after = if (to < text.length) "…" else ""
            val shift = before.length - from
            return BacklinkLine(
                before + text.substring(from, to) + after,
                links.filter { it.first < to }.map { it.first + shift..minOf(it.last, to - 1) + shift },
            )
        }
    }
}

/** Una nota que enlaza a otra, con los renglones donde lo hace, en orden. */
data class Backlink(val id: String, val path: String, val lines: List<BacklinkLine>) {
    val title: String get() = NoteSearch.title(path)

    /** La carpeta donde está, vacía en la raíz. */
    val folder: String get() = path.substringBeforeLast('/', "")
}
