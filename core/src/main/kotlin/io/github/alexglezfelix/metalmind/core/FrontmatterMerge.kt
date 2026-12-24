package io.github.alexglezfelix.metalmind.core

/** Los dos cambios de un frontmatter en uno que siga siendo YAML: ninguna clave dos veces, y nada perdido. */
internal object FrontmatterMerge {
    /** Una clave con los renglones de su valor; sin clave, un comentario o un renglón vacío. */
    private data class Field(val key: String?, val lines: List<String>)

    /**
     * [mine] y [theirs], que cambiaron [base], clave por clave: lo que cambió
     * un solo lado queda como en ese lado. Si los dos cambiaron la misma, vale
     * la de aquí y la otra queda debajo, como comentario.
     */
    fun both(base: List<String>, mine: List<String>, theirs: List<String>): List<String> {
        val old = fields(base)
        val here = fields(mine)
        val there = fields(theirs)
        // Escrito de una forma que no se entiende por renglones.
        if (old == null || here == null || there == null) return mine + theirs.map(::comment)
        val result = ArrayList<String>()
        for (field in here) {
            val before = old.find(field)
            val other = there.find(field)
            when {
                other == null -> if (field != before) result += field.lines
                other == field || other == before -> result += field.lines
                field == before -> result += other.lines
                else -> {
                    result += field.lines
                    result += other.lines.map(::comment)
                }
            }
        }
        for (field in there) if (here.find(field) == null && old.find(field) != field) result += field.lines
        return result
    }

    private fun List<Field>.find(field: Field) = firstOrNull { if (field.key == null) it == field else it.key == field.key }

    private fun comment(line: String) = if (line.isBlank() || line.startsWith('#')) line else "# $line"

    /** `null` si hay algo antes de la primera clave que no es un comentario, o una clave repetida. */
    private fun fields(lines: List<String>): List<Field>? {
        val fields = ArrayList<Field>()
        for (line in lines) {
            val key = KEY.find(line)?.groupValues?.get(1)
            when {
                key != null -> fields += Field(key.trim('"', '\''), listOf(line))
                line.isBlank() || line.startsWith('#') -> fields += Field(null, listOf(line))
                else -> {
                    // Un valor sigue aunque tenga un comentario en medio.
                    val at = fields.indexOfLast { it.key != null }
                    if (at < 0) return null
                    val whole = fields.subList(at, fields.size).flatMap { it.lines } + line
                    val owner = fields[at].key
                    while (fields.size > at) fields.removeAt(fields.lastIndex)
                    fields += Field(owner, whole)
                }
            }
        }
        val keys = fields.mapNotNull { it.key }
        return fields.takeIf { keys.size == keys.toSet().size }
    }

    /** Una clave en la primera columna: `tags:` o `"mi clave": x`, y no `- a: b`. */
    private val KEY = Regex("^(\"[^\"]*\"|'[^']*'|[^\\s#\"'{\\[-][^:]*?)\\s*:(?:\\s|$)")
}
