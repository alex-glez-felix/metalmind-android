package io.github.alexglezfelix.metalmind.core

import java.text.Normalizer

/**
 * Un resultado de búsqueda: la nota, su título y una línea donde aparece lo
 * buscado. [titleHighlights] y [highlights] son los rangos de [title] y
 * [snippet] que coinciden, para resaltarlos.
 */
data class SearchHit(
    val id: String,
    val path: String,
    val title: String,
    val snippet: String,
    val titleHighlights: List<IntRange> = emptyList(),
    val highlights: List<IntRange> = emptyList(),
)

/**
 * La búsqueda en el vault. Cada palabra de la consulta tiene que estar en el
 * título (el nombre del archivo) o en el cuerpo de la nota, sin distinguir
 * mayúsculas ni acentos (`reunion` encuentra `Reunión`), en cualquier orden.
 * Un `#tag` no busca texto: deja solo las notas con ese tag, con las mismas
 * reglas que las sugerencias (`#rust` = `#Rust`, en el cuerpo o en `tags:`).
 * Sin nada que buscar, las notas más recientes.
 *
 * Primero las que tienen todas las palabras en el título, luego las que tienen
 * alguna y al final las demás; dentro de cada grupo, la más reciente primero.
 */
object NoteSearch {
    /** La consulta ya separada: palabras plegadas con [fold] y tags como [TagName.key]. */
    data class Query(val terms: List<String>, val tags: List<String>)

    /** Una nota lista para buscar: el título y el cuerpo plegados, calculados una vez. */
    class Searchable(val path: String, private val text: String, val tags: Set<String>) {
        val title = title(path)
        val foldedTitle = fold(title)
        private val bodyStart = Frontmatter.bodyStart(text)
        val foldedBody = fold(text.substring(bodyStart))
        val body: String get() = text.substring(bodyStart)

        /**
         * El principio del cuerpo como se lee, para el fragmento. Solo se
         * calcula para las notas que salen en los resultados.
         */
        internal val lines: List<ReadLine> by lazy { NoteExcerpt.lines(text, READ_CHARS).map { ReadLine(it.text) }.toList() }
    }

    /** Una línea sin marcas de markdown, y plegada para encontrar en ella lo buscado. */
    internal class ReadLine(val text: String) {
        val folded = fold(text)

        fun hasAny(terms: List<String>) = terms.any { it in folded }
    }

    class Candidate(val id: String, val modified: Long, val note: Searchable)

    private const val SNIPPET_CHARS = 160
    private const val SNIPPET_CONTEXT = 40

    /** Cuánto de cada nota se pasa a texto sin marcas: casi todas caben enteras, y una enorme no frena la búsqueda. */
    private const val READ_CHARS = 50_000

    fun parse(query: String): Query {
        val terms = mutableListOf<String>()
        val tags = mutableListOf<String>()
        for (token in query.split(Regex("\\s+"))) {
            if (token.isEmpty() || token == "#") continue
            val name = token.removePrefix("#")
            when {
                token.startsWith('#') && TagName.isValid(name) -> tags += TagName.key(name)
                else -> terms += fold(TagName.nfc(token))
            }
        }
        return Query(terms.distinct(), tags.distinct())
    }

    /** [expand] da todas las claves que valen por la de un tag: sus alias y los que cuelgan de él. */
    fun search(notes: List<Candidate>, query: Query, limit: Int, expand: (String) -> Set<String> = ::setOf): List<SearchHit> {
        val wanted = query.tags.map(expand)
        class Match(val candidate: Candidate, val rank: Int)

        val matches = notes.mapNotNull { candidate ->
            val note = candidate.note
            if (wanted.any { keys -> note.tags.none(keys::contains) }) return@mapNotNull null
            var inTitle = 0
            for (term in query.terms) {
                when {
                    term in note.foldedTitle -> inTitle++
                    term !in note.foldedBody -> return@mapNotNull null
                }
            }
            val rank = when {
                query.terms.isEmpty() || inTitle == query.terms.size -> 0
                inTitle > 0 -> 1
                else -> 2
            }
            Match(candidate, rank)
        }
        return matches
            .sortedWith(
                compareBy<Match> { it.rank }
                    .thenByDescending { it.candidate.modified }
                    .thenBy(TagName.byteOrder) { it.candidate.note.path },
            )
            .take(limit)
            .map { hit(it.candidate, query.terms) }
    }

    private fun hit(candidate: Candidate, terms: List<String>): SearchHit {
        val note = candidate.note
        val (snippet, highlights) = cut(line(note, terms), terms)
        return SearchHit(
            id = candidate.id,
            path = note.path,
            title = note.title,
            snippet = snippet,
            titleHighlights = occurrences(note.foldedTitle, terms),
            highlights = highlights,
        )
    }

    /**
     * La primera línea donde aparece alguna palabra, como se lee: sin marcas de
     * markdown, igual que en las listas ([NoteExcerpt]). Sin palabras, o si solo
     * están en el título, la primera línea con texto.
     *
     * Si lo buscado está en algo que no se lee (la URL de un link, un comentario
     * `%% %%`), la línea va tal cual: es la única forma de ver por qué salió.
     */
    private fun line(note: Searchable, terms: List<String>): String {
        val first = terms.mapNotNull { term -> note.foldedBody.indexOf(term).takeIf { it >= 0 } }.minOrNull()
            ?: return note.lines.firstOrNull { line -> line.text.any { it.isLetterOrDigit() } }?.text.orEmpty()
        note.lines.firstOrNull { it.hasAny(terms) }?.let { return it.text }

        val body = note.body
        val start = body.lastIndexOf('\n', first - 1) + 1
        val end = body.indexOf('\n', first).let { if (it < 0) body.length else it }
        val raw = body.substring(start, end)
        // Más allá de lo que se leyó de la nota: esa línea sola.
        NoteExcerpt.lines(raw, READ_CHARS).map { ReadLine(it.text) }.firstOrNull { it.hasAny(terms) }?.let { return it.text }
        val marks = LINE_MARKS.find(raw)?.value?.length ?: 0
        return raw.substring(minOf(marks, first - start)).trimEnd()
    }

    private val LINE_MARKS = Regex("^[\\s>]*(#{1,6}\\s+|[-*+]\\s+(\\[.]\\s+)?|[0-9]+[.)]\\s+)?")

    /** [line], recortada alrededor de la primera coincidencia si es larga (`…`), y qué resaltar en ella. */
    private fun cut(line: String, terms: List<String>): Pair<String, List<IntRange>> {
        val folded = fold(line)
        var start = 0
        var end = line.length
        if (end > SNIPPET_CHARS) {
            val first = terms.mapNotNull { term -> folded.indexOf(term).takeIf { it >= 0 } }.minOrNull() ?: 0
            if (first > SNIPPET_CONTEXT) start = minOf(first - SNIPPET_CONTEXT, end - SNIPPET_CHARS)
            end = start + SNIPPET_CHARS
        }
        if (start < end && line[start].isLowSurrogate()) start++
        if (end > start && line[end - 1].isHighSurrogate()) end--
        val before = if (start > 0) "…" else ""
        val after = if (end < line.length) "…" else ""
        val highlights = occurrences(folded.substring(start, end), terms)
            .map { it.first + before.length..it.last + before.length }
        return before + line.substring(start, end) + after to highlights
    }

    /** Dónde aparece cada palabra en [folded], sin rangos encimados. */
    private fun occurrences(folded: String, terms: List<String>): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (term in terms) {
            if (term.isEmpty()) continue
            var at = folded.indexOf(term)
            while (at >= 0) {
                ranges += at until at + term.length
                at = folded.indexOf(term, at + term.length)
            }
        }
        val merged = mutableListOf<IntRange>()
        for (range in ranges.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                merged[merged.size - 1] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }

    /** El título de una nota: el nombre del archivo sin `.md` ni carpetas. */
    fun title(path: String): String {
        val name = path.substringAfterLast('/')
        return if (name.endsWith(".md", ignoreCase = true)) name.dropLast(3) else name
    }

    /**
     * Para comparar sin mayúsculas ni acentos, y del mismo largo que [s], así
     * una posición en lo plegado es la misma en el original: cada letra se
     * cambia por su base (`É` → `e`, `ñ` → `n`). Espera el texto en NFC.
     */
    fun fold(s: String): String {
        val out = CharArray(s.length)
        for (i in s.indices) out[i] = foldChar(s[i])
        return String(out)
    }

    private fun foldChar(c: Char): Char {
        if (c < '\u0080') return c.lowercaseChar()
        if (c.isSurrogate()) return c
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
        return base.lowercaseChar()
    }
}
