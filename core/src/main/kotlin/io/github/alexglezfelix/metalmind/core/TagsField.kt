package io.github.alexglezfelix.metalmind.core

/**
 * Agregar tags al `tags:` del frontmatter de una nota nueva tocando solo ese
 * campo, como `tags_field.rs` de Metalmind: una lista se alarga en su estilo,
 * con sus comentarios; un texto se vuelve lista; sin frontmatter, recibe uno.
 */
object TagsField {
    /**
     * [text] con [tags] después de los que ya tenga; `null` si alguno no es un
     * tag, el frontmatter tiene errores o `tags` no se puede alargar sin
     * reescribir lo demás.
     */
    fun with(text: String, tags: List<String>): String? {
        val wanted = tags.map { it.trim().removePrefix("#") }.distinctBy(TagName::key)
        if (!wanted.all(TagName::isValid)) return null
        if (wanted.isEmpty()) return text
        val split = Frontmatter.split(text)
        val edited = if (split == null) {
            val at = Frontmatter.bodyStart(text)
            text.replaceRange(at, at, "---\ntags: ${flow(wanted)}\n---\n")
        } else {
            val present = read(split.yaml) ?: return null
            val keys = present.mapTo(HashSet(), TagName::key)
            val missing = wanted.filter { TagName.key(it) !in keys }
            if (missing.isEmpty()) return text
            val base = text.indexOf('\n') + 1
            text.replaceRange(base, base + split.yaml.length, extended(split.yaml, present, missing, if ("\r\n" in text.substring(0, split.body)) "\r\n" else "\n"))
        }
        // Leída otra vez, los dice todos.
        val now = Frontmatter.split(edited)?.let { read(it.yaml) }?.mapTo(HashSet(), TagName::key) ?: return null
        return edited.takeIf { wanted.all { TagName.key(it) in now } }
    }

    /** Los tags de [yaml], sin `#`; `null` si está roto o alguno no lo es. */
    internal fun read(yaml: String): List<String>? {
        val field = try {
            val root = YamlNode.parse(yaml)
            if (root == null || root.isNull) return emptyList()
            if (!root.isMap) return null
            root.entries("la nota").firstOrNull { it.key == "tags" }?.value
        } catch (_: ConfigException) {
            return null
        }
        if (field == null || field.isNull) return emptyList()
        val tags = field.items.filterNot { it.isNull }.map { (it.plain ?: return null).trim().removePrefix("#") }.filter { it.isNotEmpty() }
        return tags.takeIf { it.all(TagName::isValid) }
    }

    private fun extended(yaml: String, present: List<String>, missing: List<String>, eol: String): String {
        val field = Field.find(yaml) ?: return "tags: ${flow(missing)}$eol$yaml"
        val value = yaml.substring(field.valueStart, field.valueEnd)
        val inline = value.trim()
        return when {
            inline.isEmpty() && !field.continues -> yaml.replaceRange(field.valueStart, field.valueEnd, " ${flow(missing)}")
            inline.isEmpty() -> block(yaml, field, missing, eol)
            inline.startsWith('[') && inline.endsWith(']') -> inFlow(yaml, field, missing)
            else -> null
        } ?: yaml.replaceRange(field.start, field.end, "tags: ${flow(present + missing)}${yaml.substring(field.valueEnd, field.lineEnd)}$eol")
    }

    /** `- tag` tras el último elemento, con su sangría. */
    private fun block(yaml: String, field: Field, missing: List<String>, eol: String): String? {
        val line = field.lastItem ?: return null
        val indent = line.length - line.trimStart(' ', '\t').length
        val gap = line.drop(indent + 1).takeWhile { it == ' ' || it == '\t' }
        val prefix = line.take(indent) + "-" + gap.ifEmpty { " " }
        val open = if (yaml.substring(0, field.end).endsWith('\n')) "" else eol
        return yaml.replaceRange(field.end, field.end, open + missing.joinToString("") { "$prefix${TagPageEdit.scalar(it)}$eol" })
    }

    /** `, tag` tras el último de una lista entre corchetes de un solo renglón. */
    private fun inFlow(yaml: String, field: Field, missing: List<String>): String {
        val value = yaml.substring(field.valueStart, field.valueEnd)
        val open = field.valueStart + value.indexOf('[') + 1
        val close = field.valueStart + value.lastIndexOf(']')
        val names = missing.joinToString(", ") { TagPageEdit.scalar(it) }
        val items = yaml.substring(open, close)
        if (items.isBlank()) return yaml.replaceRange(open, close, names)
        // Antes de una coma final, que YAML permite: `[a,]` queda `[a, b,]`.
        val end = open + items.trimEnd().removeSuffix(",").trimEnd().length
        return yaml.replaceRange(end, end, ", $names")
    }

    private fun flow(tags: List<String>) = tags.joinToString(", ", "[", "]") { TagPageEdit.scalar(it) }

    /** La clave `tags` del primer nivel, y lo que ocupa. */
    private class Field(
        val start: Int,
        /** Tras sus renglones; los comentarios que siguen al valor no son suyos. */
        val end: Int,
        val valueStart: Int,
        val valueEnd: Int,
        /** El fin de su primer renglón, sin el salto: entre [valueEnd] y aquí va su comentario. */
        val lineEnd: Int,
        /** Si el valor sigue en los renglones de abajo. */
        val continues: Boolean,
        /** El último de esos que empieza con `-`. */
        val lastItem: String?,
    ) {
        companion object {
            private val KEY = Regex("^(?:tags|\"tags\"|'tags')[ \\t]*:(?=\\s|$)")

            fun find(yaml: String): Field? {
                var start = 0
                while (start < yaml.length) {
                    val next = after(yaml, start)
                    val line = yaml.substring(start, next)
                    val key = KEY.find(line)
                    if (key != null) return of(yaml, start, next, start + key.value.length)
                    start = next
                }
                return null
            }

            private fun of(yaml: String, start: Int, next: Int, valueStart: Int): Field {
                val lineEnd = start + yaml.substring(start, next).trimEnd('\n', '\r').length
                val valueEnd = valueStart + commentStart(yaml.substring(valueStart, lineEnd))
                var end = next
                var item: String? = null
                var continues = false
                var at = next
                while (at < yaml.length) {
                    val after = after(yaml, at)
                    val line = yaml.substring(at, after)
                    val text = line.trim()
                    if (text.isNotEmpty() && !text.startsWith('#')) {
                        if (line[0] != ' ' && line[0] != '\t' && line[0] != '-') break
                        if (text.startsWith('-')) item = line
                        end = after
                        continues = true
                    }
                    at = after
                }
                return Field(start, end, valueStart, valueEnd, lineEnd, continues, item)
            }

            private fun after(yaml: String, from: Int) = yaml.indexOf('\n', from).let { if (it < 0) yaml.length else it + 1 }

            /** Dónde empieza el comentario de un valor, con sus espacios: un `#` tras un espacio y fuera de comillas. */
            private fun commentStart(value: String): Int {
                var quote: Char? = null
                var previous = ' '
                for ((at, c) in value.withIndex()) {
                    when {
                        quote != null -> if (c == quote) quote = null
                        c == '#' && previous.isWhitespace() -> return value.substring(0, at).trimEnd(' ', '\t').length
                        c == '"' || c == '\'' -> quote = c
                    }
                    previous = c
                }
                return value.length
            }
        }
    }
}
