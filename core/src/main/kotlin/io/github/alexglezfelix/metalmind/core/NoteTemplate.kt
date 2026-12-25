package io.github.alexglezfelix.metalmind.core

import java.time.ZonedDateTime

/** Una plantilla del vault: su ruta dentro de la carpeta de plantillas, sin `.md` (`trabajo/semanal`). */
data class TemplateItem(val id: String, val name: String)

/**
 * Las plantillas de Metalmind (docs/plantillas.md del escritorio): notas en una
 * carpeta del vault, con `{{title}}`, `{{date}}`, `{{time}}`, `{{date:FORMATO}}`
 * y `{{time:FORMATO}}`. Aquí solo se usan; se escriben en el escritorio.
 */
object NoteTemplate {
    /** `templates_folder` de fábrica en el escritorio. */
    const val DEFAULT_FOLDER = "plantillas"

    /**
     * Lo escrito como carpeta de plantillas, listo para usarse, o `null` si no
     * es una carpeta del vault (`/x`, `../x`, `a//b`, una oculta).
     */
    fun folder(text: String): String? {
        val folder = text.trim().removeSuffix("/")
        return folder.takeIf { it.split('/').none { part -> part.isBlank() || part.startsWith('.') } }
    }

    /**
     * El nombre que pide la página de un tag, si es una ruta de la carpeta sin
     * `.md` (`trabajo/semanal`); `null` si no (`../x`, `/x`, una oculta).
     */
    fun name(text: String): String? =
        text.takeIf { it.trim() == it && '\u0000' !in it && it.split('/').none { part -> part.isEmpty() || part.startsWith('.') } }

    /** Las de [folder] y sus subcarpetas, en orden de bytes como en el escritorio. */
    fun list(index: VaultIndex, folder: String): List<TemplateItem> =
        index.notes(NoteSource.InFolder(folder))
            .map { TemplateItem(it.id, it.path.removePrefix("$folder/").dropLast(NoteName.EXTENSION.length)) }
            .sortedWith(compareBy(TagName.byteOrder) { it.name })

    /** La que se llama [name]; una `é` de un carácter o de dos es la misma. */
    fun find(index: VaultIndex, folder: String, name: String): TemplateItem? {
        val wanted = TagName.nfc(name)
        return list(index, folder).firstOrNull { TagName.nfc(it.name) == wanted }
    }

    /**
     * La plantilla ya llena: el texto, dónde empieza a escribirse, las
     * variables mal escritas, que se quedan tal cual, y si no se le pudieron
     * poner los tags.
     */
    data class Filled(val text: String, val cursor: Int, val problems: List<String>, val withoutTags: Boolean = false)

    /** Si usa `{{title}}`: entonces hay que preguntar el nombre de la nota. */
    fun asksTitle(template: String): Boolean {
        var asked = false
        expand(template) { inner -> value(inner, "", EPOCH).also { if (inner.trim() == "title") asked = true } }
        return asked
    }

    /**
     * Llena [template] y pone [written], lo que ya había en la captura, donde
     * quedaría el cursor, como `metalmind add --template`: nada de lo escrito se
     * pierde. Si lo escrito tiene su frontmatter, como al cambiar de plantilla,
     * se juntan los dos ([joined]). [tags] van a su `tags:`, tras los que ya tenga.
     */
    fun fill(template: String, title: String, now: ZonedDateTime, written: String = "", tags: List<String> = emptyList()): Filled {
        // El campo de texto usa `\n`; un BOM sería un carácter invisible al principio.
        val (expanded, problems) = expand(template.removePrefix("\uFEFF").replace("\r\n", "\n")) { value(it, title, now) }
        val join = joined(expanded, written)
        val plain = join ?: expanded
        val tagged = TagsField.with(plain, tags)
        val text = tagged ?: plain
        val cursor = firstGap(text)
        val body = (if (join == null) written else written.substring(Frontmatter.bodyStart(written))).trimEnd('\n', '\r')
        if (body.isBlank()) return Filled(text, cursor, problems, tagged == null)
        val before = text.substring(0, cursor)
        var after = text.substring(cursor)
        var lead = ""
        // Al final de una línea, el salto que la cierra pasa a cerrar lo escrito.
        if (before.isNotEmpty() && !before.endsWith('\n')) {
            lead = "\n"
            after = after.removePrefix("\n")
        }
        val end = before.length + lead.length + body.length
        val whole = (before + lead + body + "\n" + after).trimEnd('\n') + "\n"
        return Filled(whole, end, problems, tagged == null)
    }

    /**
     * [template] con un solo frontmatter: el de [written], tal como está, y
     * después los campos que solo tiene el de la plantilla. Los tags son los de
     * los dos. `null` si lo escrito no tiene, o si alguno está escrito de una
     * forma que no se puede juntar: entonces lo escrito va entero en el cuerpo.
     */
    private fun joined(template: String, written: String): String? {
        val mine = Frontmatter.split(written) ?: return null
        val known = fields(mine.yaml) ?: return null
        val other = Frontmatter.split(template)
        val rest = StringBuilder()
        if (other != null) {
            val fields = fields(other.yaml) ?: return null
            // Lo que va antes del primero, que solo puede ser un comentario, también.
            rest.append(other.yaml, 0, fields.values.firstOrNull()?.first ?: other.yaml.length)
            for ((key, at) in fields) if (key !in known) rest.append(other.yaml, at.first, at.last + 1)
        }
        val text = "---\n" + mine.yaml + rest + "---\n" + template.substring(Frontmatter.bodyStart(template))
        val tags = other?.let { TagsField.read(it.yaml) ?: return null }.orEmpty()
        // Leído otra vez, que siga valiendo: un campo pudo usar algo de otro que ya no está.
        return TagsField.with(text, tags)?.takeIf { done -> Frontmatter.split(done)?.let { fields(it.yaml) } != null }
    }

    /** Las claves del primer nivel de [yaml] y lo que ocupa cada una, hasta la siguiente; `null` si no va una por renglón. */
    private fun fields(yaml: String): Map<String, IntRange>? {
        val entries = try {
            val root = YamlNode.parse(yaml)
            if (root == null || root.isNull) return emptyMap()
            if (!root.isBlockMap) return null
            root.entries("la nota")
        } catch (_: ConfigException) {
            return null
        }
        if (entries.any { it.column != 0 }) return null
        val starts = entries.map { yaml.offsetByCodePoints(0, it.start ?: return null) }
        return entries.withIndex().associate { (n, entry) -> entry.key to (starts[n] until (starts.getOrNull(n + 1) ?: yaml.length)) }
    }

    /**
     * Cambia cada variable por lo que dé [value], sin volver a leer lo que se
     * pone: un título con `{{date}}` queda escrito así. Con `null`, o si no se
     * cierra en su línea, se queda como está y va en la lista de problemas.
     */
    private fun expand(template: String, value: (String) -> String?): Pair<String, List<String>> {
        val out = StringBuilder()
        val problems = mutableListOf<String>()
        var copied = 0
        var from = 0
        while (true) {
            var open = template.indexOf("{{", from)
            if (open < 0) break
            // En `{{{date}}}` la variable es la del último par de llaves.
            while (template.getOrNull(open + 2) == '{') open++
            val inner = open + 2
            val lineEnd = template.indexOf('\n', inner).let { if (it < 0) template.length else it }
            val line = template.substring(inner, lineEnd)
            val close = line.indexOf("}}")
            if (close < 0 || "{{" in line.substring(0, close)) {
                problems += "{{"
                from = inner
                continue
            }
            val end = inner + close + 2
            val filled = value(line.substring(0, close))
            if (filled == null) {
                problems += template.substring(open, end)
            } else {
                out.append(template, copied, open).append(filled)
                copied = end
            }
            from = end
        }
        return out.append(template, copied, template.length).toString() to problems
    }

    private fun value(inner: String, title: String, now: ZonedDateTime): String? {
        val variable = inner.trim()
        val name = variable.substringBefore(':')
        val format = if (':' in variable) variable.substringAfter(':') else null
        return when {
            name == "title" && format == null -> title
            name == "date" && format == null -> DateFormat.DATE.format(now)
            name == "time" && format == null -> DateFormat.TIME.format(now)
            name == "date" || name == "time" -> DateFormat.parse(format!!)?.format(now)
            else -> null
        }
    }

    private val EPOCH = ZonedDateTime.parse("1970-01-01T00:00:00Z")

    private class Heading(val level: Int, val start: Int, val end: Int)

    /**
     * Dónde empieza a escribir quien usa la plantilla, como `gap.rs` del
     * escritorio: bajo el primer encabezado cuya sección está vacía, sin contar
     * uno que solo tiene subsecciones (el `# Título` sobre `## Resumen`). Sin
     * eso, en la primera línea vacía del cuerpo; y si no hay, al final.
     */
    internal fun firstGap(text: String): Int {
        val body = Frontmatter.bodyStart(text)
        val headings = headings(text, body)
        for ((i, heading) in headings.withIndex()) {
            val next = headings.getOrNull(i + 1)
            if (next != null && next.level > heading.level) continue
            val start = lineAfter(text, heading.end)
            if (text.substring(start, next?.start ?: text.length).isNotBlank()) continue
            return if (isBlankLine(text, start)) start else heading.end
        }
        var line = body
        while (line < text.length) {
            if (isBlankLine(text, line)) return line
            line = lineAfter(text, line)
        }
        return text.trimEnd('\n', '\r').length
    }

    /** Los `# títulos` del cuerpo, sin los de bloques de código ni comentarios `%%`. */
    private fun headings(text: String, body: Int): List<Heading> {
        val found = mutableListOf<Heading>()
        var fence: String? = null
        var comment = false
        var start = body
        while (start < text.length) {
            val end = lineEnd(text, start)
            val line = text.substring(start, end).removeSuffix("\r")
            val marks = FENCE.find(line)?.groupValues?.get(1)
            val open = fence
            when {
                open != null -> if (marks != null && marks.startsWith(open) && line.trim() == marks) fence = null
                marks != null && !comment -> fence = marks
                else -> {
                    if (!comment) {
                        HEADING.find(line)?.let { found += Heading(it.groupValues[1].length, start, start + line.length) }
                    }
                    if (line.windowed(2).count { it == "%%" } % 2 == 1) comment = !comment
                }
            }
            start = end + 1
        }
        return found
    }

    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \t]|$)")
    private val FENCE = Regex("^\\s*(`{3,}|~{3,})")

    private fun lineEnd(text: String, from: Int) = text.indexOf('\n', from).let { if (it < 0) text.length else it }

    private fun lineAfter(text: String, from: Int) = minOf(lineEnd(text, from) + 1, text.length)

    private fun isBlankLine(text: String, start: Int) =
        start < text.length && text.substring(start, lineEnd(text, start)).isBlank()
}
