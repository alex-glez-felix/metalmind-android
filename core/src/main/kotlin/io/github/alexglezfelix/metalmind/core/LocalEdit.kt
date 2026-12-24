package io.github.alexglezfelix.metalmind.core

/** Cambiar lo que va de [start] a [end] por [text], y dejar la selección de [selectionStart] a [selectionEnd]. */
data class LocalEdit(val start: Int, val end: Int, val text: String, val selectionStart: Int, val selectionEnd: Int)

/**
 * Las reglas de la captura ([Formatting], [TagCompletion], [LinkCompletion])
 * sobre una nota larga: miran solo los renglones de la selección y los de al
 * lado, y dicen qué cambiar, en vez de copiar la nota en cada tecla.
 */
object LocalEdits {
    /** [format] sobre la selección de [start] a [end]. */
    fun format(text: CharSequence, start: Int, end: Int, format: (String, Int, Int) -> Formatted): LocalEdit {
        // Un renglón de más por lado: ahí están las vallas de un bloque de código y el elemento de antes.
        val from = lineStart(text, maxOf(0, lineStart(text, start) - 1))
        val to = lineEnd(text, minOf(text.length, lineEnd(text, end) + 1))
        val window = text.substring(from, to)
        val done = format(window, start - from, end - from)
        return change(window, done.text, from, done.start, done.end)
    }

    /**
     * Si los [count] caracteres que hay ahora desde [start] son un Enter, y no
     * algo pegado: solo el salto, o la palabra que el teclado tenía a medias
     * desde [composing] (-1, ninguna), quizá corregida, con el salto detrás.
     */
    fun typedBreak(text: CharSequence, start: Int, count: Int, composing: Int): Boolean {
        val end = start + count
        if (count == 0 || text[end - 1] != '\n') return false
        return count == 1 || composing in 0..start && (start until end - 1).none { text[it] == '\n' }
    }

    /** Lo que hace Enter en una lista, con el salto ya escrito antes de [cursor]; ver [Formatting.newline]. */
    fun newline(text: CharSequence, cursor: Int): LocalEdit? {
        if (cursor < 1 || text[cursor - 1] != '\n') return null
        val from = lineStart(text, cursor - 1)
        val window = text.substring(from, lineEnd(text, cursor))
        val done = Formatting.newline(window, cursor - from) ?: return null
        return change(window, done.text, from, done.start, done.end)
    }

    /** El `#tag` o el `[[link]]` que se está escribiendo en [cursor]. */
    fun query(text: CharSequence, cursor: Int): Query? {
        val from = lineStart(text, cursor)
        // Con su salto: lo que sigue al cursor decide si hace falta un espacio.
        val line = text.substring(from, minOf(text.length, lineEnd(text, cursor) + 1))
        LinkCompletion.at(line, cursor - from)?.let { return Query.Link(from, line, it) }
        TagCompletion.at(line, cursor - from)?.let { return Query.Tag(from, line, it) }
        return null
    }

    /** Lo que hay que completar, con su renglón [line], que empieza en [from]. */
    sealed interface Query {
        val prefix: String

        /** Pone lo elegido: el nombre del tag o el destino del link. */
        fun accept(name: String): LocalEdit

        data class Tag(private val from: Int, private val line: String, private val at: TagQuery) : Query {
            override val prefix get() = at.prefix
            override fun accept(name: String) = TagCompletion.accept(line, at, name).let { change(line, it.text, from, it.cursor, it.cursor) }
        }

        data class Link(private val from: Int, private val line: String, private val at: LinkQuery) : Query {
            override val prefix get() = at.prefix
            override fun accept(name: String) = LinkCompletion.accept(line, at, name).let { change(line, it.text, from, it.cursor, it.cursor) }
        }
    }

    /** De [old] a [new], que empiezan en [from], sin tocar lo que tienen igual al principio y al final. */
    private fun change(old: String, new: String, from: Int, selectionStart: Int, selectionEnd: Int): LocalEdit {
        val shorter = minOf(old.length, new.length)
        var head = 0
        while (head < shorter && old[head] == new[head]) head++
        var tail = 0
        while (tail < shorter - head && old[old.length - 1 - tail] == new[new.length - 1 - tail]) tail++
        return LocalEdit(from + head, from + old.length - tail, new.substring(head, new.length - tail), from + selectionStart, from + selectionEnd)
    }

    // Con un bucle y no con `lastIndexOf`: sobre un campo de texto, ese copia todo.
    private fun lineStart(text: CharSequence, at: Int): Int {
        var i = at
        while (i > 0 && text[i - 1] != '\n') i--
        return i
    }

    private fun lineEnd(text: CharSequence, at: Int): Int {
        var i = at
        while (i < text.length && text[i] != '\n') i++
        return i
    }
}
