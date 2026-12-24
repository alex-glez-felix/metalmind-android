package io.github.alexglezfelix.metalmind.core

/** Un campo nuevo para la página de un tag; `null` o una lista vacía lo quitan. */
sealed interface PageChange {
    data class Color(val color: TagColor?) : PageChange
    data class Icon(val icon: TagIcon?) : PageChange

    /** Nombres de tag válidos, sin `#`. */
    data class Aliases(val names: List<String>) : PageChange
    data class Parents(val names: List<String>) : PageChange
}

/**
 * Cambia campos en la página de un tag como `plan_page_change` de Metalmind:
 * cada uno entero, y el resto byte a byte. Si el YAML no se puede cambiar así
 * (roto, `{a: 1}`, una clave repetida), no lo toca.
 */
object TagPageEdit {
    /** Una página nueva con [changes]; vacía si no dicen nada. */
    fun create(changes: List<PageChange>): String {
        val lines = changes.mapNotNull { change -> value(change)?.let { "${key(change)}: $it\n" } }
        return if (lines.isEmpty()) "" else lines.joinToString("", "---\n", "---\n")
    }

    /** Si los campos de [page] se pueden cambiar. */
    fun canEdit(page: String): Boolean = block(page) !is Block.Unreadable

    /** [page] con [changes], o `null` si no se puede sin tocar otra cosa. */
    fun apply(page: String, changes: List<PageChange>): String? {
        val edited = changes.fold(page) { text, change -> apply(text, change) ?: return null }
        return edited.takeIf { it == page || onlyChanged(page, it, changes) }
    }

    private fun apply(page: String, change: PageChange): String? {
        val key = key(change)
        val value = value(change)
        // Con los finales de línea de la página.
        val eol = if (page.substringBefore('\n', "").endsWith('\r')) "\r\n" else "\n"
        return when (val block = block(page)) {
            Block.Unreadable -> null
            is Block.None -> if (value == null) page else page.replaceRange(block.at, block.at, "---$eol$key: $value$eol---$eol")
            is Block.Fields -> {
                val field = block.fields.firstOrNull { it.key == key }
                val line = value?.let { "$key: $it$eol" }.orEmpty()
                when {
                    field != null && !field.replaceable -> null
                    field != null -> page.replaceRange(field.start, field.end, line)
                    else -> page.replaceRange(block.end, block.end, line)
                }
            }
        }
    }

    private sealed interface Block {
        /** Sin frontmatter: va en [at], tras el BOM. */
        class None(val at: Int) : Block

        /** Los campos, y dónde empieza el `---` que los cierra. */
        class Fields(val fields: List<Field>, val end: Int) : Block
        data object Unreadable : Block
    }

    /** Lo que ocupa una clave: su renglón y los de su valor. */
    private class Field(val key: String, val start: Int, val end: Int, val replaceable: Boolean)

    private fun block(page: String): Block {
        val split = Frontmatter.split(page) ?: return Block.None(if (page.startsWith('\uFEFF')) 1 else 0)
        val from = page.indexOf('\n') + 1
        val end = from + split.yaml.length
        val entries = entries(split.yaml) ?: return Block.Unreadable
        val starts = entries.map { entry ->
            // Sangrado, o con `? clave`: un renglón nuevo no encajaría.
            if (entry.column != 0) return Block.Unreadable
            split.yaml.offsetByCodePoints(0, entry.start ?: return Block.Unreadable)
        }
        val fields = entries.mapIndexed { n, entry ->
            val next = starts.getOrNull(n + 1) ?: split.yaml.length
            Field(entry.key, from + starts[n], from + lastLine(split.yaml, starts[n], next), !entry.value.isBlockText)
        }
        return Block.Fields(fields, end)
    }

    /** Las claves del primer nivel; ninguna si está vacío o solo tiene comentarios. `null` si no se puede editar. */
    private fun entries(yaml: String): List<YamlNode.Entry>? = try {
        val root = YamlNode.parse(yaml)
        when {
            root == null || root.isNull -> emptyList()
            root.isBlockMap -> root.entries("la página")
            else -> null
        }
    } catch (_: ConfigException) {
        null
    }

    /** Tras el último renglón de [start] a [next] que no está vacío ni es un comentario: esos se quedan. */
    private fun lastLine(yaml: String, start: Int, next: Int): Int {
        var end = start
        var line = start
        while (line < next) {
            val after = yaml.indexOf('\n', line).let { if (it < 0) yaml.length else it + 1 }
            val text = yaml.substring(line, after).trim()
            if (line == start || text.isNotEmpty() && !text.startsWith('#')) end = after
            line = after
        }
        return end
    }

    /** Leída otra vez, dice lo que se pidió y lo demás dice lo mismo. */
    private fun onlyChanged(before: String, after: String, changes: List<PageChange>): Boolean {
        fun fields(page: String) = Frontmatter.split(page)?.let { entries(it.yaml) }?.associate { it.key to it.value.content }
        val keys = changes.mapTo(HashSet(), ::key)
        val old = if (Frontmatter.split(before) == null) emptyMap() else fields(before) ?: return false
        val new = fields(after) ?: return false
        if (old - keys != new - keys) return false
        val page = TagPage.of("", after)
        return changes.all { it.isIn(page) }
    }

    private fun PageChange.isIn(page: TagPage): Boolean = when (this) {
        is PageChange.Color -> page.color == color
        is PageChange.Icon -> page.icon == icon
        is PageChange.Aliases -> page.aliases.map(TagName::nfc) == distinct(names).map(TagName::nfc)
        is PageChange.Parents -> page.parents.map(TagName::nfc) == distinct(names).map(TagName::nfc)
    }

    fun key(change: PageChange): String = when (change) {
        is PageChange.Color -> "color"
        is PageChange.Icon -> "icon"
        is PageChange.Aliases -> "aliases"
        is PageChange.Parents -> "parents"
    }

    private fun value(change: PageChange): String? = when (change) {
        is PageChange.Color -> when (val color = change.color) {
            null -> null
            is TagColor.Named -> scalar(color.name)
            // Sin comillas sería un comentario.
            is TagColor.Hex -> "\"#%06x\"".format(color.rgb)
        }
        is PageChange.Icon -> when (val icon = change.icon) {
            null -> null
            is TagIcon.Emoji -> scalar(icon.text)
            is TagIcon.FromSet -> scalar("${icon.set}:${icon.name}")
        }
        is PageChange.Aliases -> list(change.names)
        is PageChange.Parents -> list(change.names)
    }

    private fun list(names: List<String>) = distinct(names).takeIf { it.isNotEmpty() }?.joinToString(", ", "[", "]") { scalar(it) }

    private fun distinct(names: List<String>) = names.distinctBy(TagName::key)

    /**
     * [text] para que YAML lo lea como el mismo texto, también dentro de una
     * lista: entre comillas solo si sin ellas sería otra cosa. Como
     * `yaml_scalar` de Metalmind.
     */
    internal fun scalar(text: String): String {
        val startsLikeOther = text.isEmpty() || text[0] in '0'..'9' || text[0] in "-+.#&*!|>%@`'\"?:,[]{}~"
        val keyword = listOf("null", "true", "false").any { it.equals(text, ignoreCase = true) }
        val breaks = text.any { it in ",[]{}\"\\" } || ": " in text || " #" in text || text.endsWith(':') || text.endsWith(' ')
        return if (startsLikeOther || keyword || breaks) "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else text
    }
}
