package io.github.alexglezfelix.metalmind.core

/** Un lugar que cambió distinto en los dos lados; [base] es lo que decía antes. */
data class MergeConflict(val mine: List<String>, val theirs: List<String>, val base: List<String> = emptyList())

enum class MergeChoice {
    Mine,
    Theirs,

    /** Los dos cambios. Si un lado no cambió nada ahí, es el del otro. */
    Both,
}

/**
 * Lo escrito en el teléfono puesto en la nota como esté ahora (docs/edicion.md
 * §8). Se juntan solo los cambios que no se tocan: entre los de un lado y los
 * del otro tiene que quedar algún renglón igual.
 */
class MergedNote internal constructor(private val bom: Boolean, private val parts: List<Part>) {
    internal sealed interface Part {
        class Lines(val lines: List<NoteLine?>, val texts: List<String>) : Part
        class Conflict(val base: List<String>, val mine: Lines, val theirs: Lines, val frontmatter: Boolean) : Part {
            fun both(): List<Lines> = when {
                mine.texts == base -> listOf(theirs)
                theirs.texts == base -> listOf(mine)
                // Una detrás de otra dejaría claves repetidas, y eso ya no es YAML.
                frontmatter -> listOf(typed(FrontmatterMerge.both(base, mine.texts, theirs.texts)))
                else -> listOf(mine, theirs)
            }
        }

        companion object {
            /** Renglones nuevos: su salto será el de su vecino. */
            fun typed(texts: List<String>) = Lines(List(texts.size) { null }, texts)
        }
    }

    val conflicts: List<MergeConflict> = parts.filterIsInstance<Part.Conflict>().map { MergeConflict(it.mine.texts, it.theirs.texts, it.base) }

    /** La nota, con lo que se eligió para cada uno de [conflicts]. */
    fun bytes(choices: List<MergeChoice> = emptyList()): ByteArray {
        require(choices.size == conflicts.size) { "${conflicts.size} choques y ${choices.size} respuestas" }
        return lines(choices).bytes()
    }

    internal fun lines(choices: List<MergeChoice>): NoteLines {
        val left = choices.iterator()
        return build { conflict ->
            when (left.next()) {
                MergeChoice.Mine -> listOf(conflict.mine)
                MergeChoice.Theirs -> listOf(conflict.theirs)
                MergeChoice.Both -> conflict.both()
            }
        }
    }

    /** Lo de fuera como está, más los renglones que solo están en lo mío: para poner encima lo que se escribió después. */
    internal fun replayed(): NoteLines = build { conflict ->
        val old = conflict.base.toMutableList()
        listOf(conflict.theirs, Part.typed(conflict.mine.texts.filterNot(old::remove)))
    }

    private fun build(choose: (Part.Conflict) -> List<Part.Lines>): NoteLines {
        val chosen = parts.flatMap { part ->
            when (part) {
                is Part.Lines -> listOf(part)
                is Part.Conflict -> choose(part)
            }
        }
        val texts = chosen.flatMap { it.texts }
        val lines = chosen.flatMap { it.lines }
        // El que no tiene salto (uno nuevo, o el que era último) lleva el de su vecino.
        val ends = arrayOfNulls<String>(lines.size)
        var near: String? = null
        for (i in lines.indices) {
            near = lines[i]?.end?.ifEmpty { null } ?: near
            ends[i] = near
        }
        near = null
        for (i in lines.indices.reversed()) {
            near = lines[i]?.end?.ifEmpty { null } ?: near
            if (ends[i] == null) ends[i] = near ?: "\n"
        }
        return NoteLines(bom, texts.mapIndexed { i, text -> NoteLine(text, if (i == texts.lastIndex) "" else ends[i]!!) })
    }
}

object NoteMerge {
    /**
     * Junta [mine], el texto escrito a partir de [base], con [theirs], la nota
     * de ahora. Lo que no cambió [mine] sale de los bytes de [theirs]. Con [ask],
     * nada se junta solo: cada cambio de cualquiera de los dos es un choque.
     */
    fun merge(base: NoteLines, mine: String, theirs: NoteLines, ask: Boolean = false): MergedNote {
        val old = base.lines.map { it.text }
        // Lo pegado puede traer saltos de Windows: aquí el salto lo pone la nota.
        val known = old.filterTo(HashSet()) { it.endsWith('\r') }
        val here = mine.split('\n').map { if (it.endsWith('\r') && it !in known) it.removeSuffix("\r") else it }
        val there = theirs.lines.map { it.text }
        val ours = LineDiff.changes(old, here)
        val others = LineDiff.changes(old, there)

        val parts = ArrayList<MergedNote.Part>()
        fun lines(from: Int, to: Int) = MergedNote.Part.Lines(theirs.lines.subList(from, to), there.subList(from, to))
        fun typed(from: Int, to: Int) = MergedNote.Part.typed(here.subList(from, to))

        // Por dónde va cada lado: los renglones sin cambios avanzan parejos.
        var at = 0
        var mineAt = 0
        var theirsAt = 0
        for (group in groups(ours, others, frontmatter(base))) {
            parts += lines(theirsAt, theirsAt + group.start - at)
            mineAt += group.start - at
            theirsAt += group.start - at
            val length = group.end - group.start
            val mineEnd = mineAt + length + group.mine.sumOf { it.growth }
            val theirsEnd = theirsAt + length + group.theirs.sumOf { it.growth }
            val typed = typed(mineAt, mineEnd)
            val arrived = lines(theirsAt, theirsEnd)
            when {
                // Igual en los dos: el de la nota, con su salto.
                group.mine.isEmpty() && !ask || typed.texts == arrived.texts -> parts += arrived
                ask -> parts += MergedNote.Part.Conflict(old.subList(group.start, group.end), typed, arrived, group.frontmatter)
                group.theirs.isEmpty() -> parts += typed
                bothAppend(group, old) -> {
                    // Lo de fuera y después lo de aquí, como agregar al final. Si
                    // empiezan igual, eso va una vez: puede ser lo mío, que ya llegó.
                    val same = sameStart(typed.texts, arrived.texts)
                    val rest = typed(mineAt + same, mineEnd)
                    if (rest.texts.all { it.isEmpty() }) {
                        parts += arrived
                    } else {
                        // El salto del final de lo de fuera separa los dos, no es un renglón.
                        val ended = arrived.texts.size > 1 && arrived.texts.last().isEmpty() && group.end == old.size
                        parts += if (ended) lines(theirsAt, theirsEnd - 1) else arrived
                        parts += rest
                    }
                }
                group.frontmatter -> parts += MergedNote.Part.Conflict(old.subList(group.start, group.end), typed, arrived, frontmatter = true)
                else -> {
                    // Lo que empieza o termina igual en los dos no choca: elegir las dos lo repetiría.
                    val head = sameStart(typed.texts, arrived.texts)
                    val tail = sameStart(typed.texts.drop(head).asReversed(), arrived.texts.drop(head).asReversed())
                    val mineRest = typed(mineAt + head, mineEnd - tail)
                    val theirsRest = lines(theirsAt + head, theirsEnd - tail)
                    parts += lines(theirsAt, theirsAt + head)
                    if (group.start == group.end && (mineRest.texts.isEmpty() || theirsRest.texts.isEmpty())) {
                        // Los dos agregaron ahí, y uno tiene todo lo del otro.
                        parts += mineRest
                        parts += theirsRest
                    } else {
                        parts += MergedNote.Part.Conflict(old.subList(group.start, group.end), mineRest, theirsRest, frontmatter = false)
                    }
                    parts += lines(theirsEnd - tail, theirsEnd)
                }
            }
            at = group.end
            mineAt = mineEnd
            theirsAt = theirsEnd
        }
        parts += lines(theirsAt, there.size)
        return MergedNote(theirs.bom, parts)
    }

    private val LineChange.growth get() = (newEnd - newStart) - (oldEnd - oldStart)

    /** Cambios que se tocan, con los renglones de la base que abarcan. */
    private class Group(var start: Int, var end: Int) {
        var frontmatter = false
        val mine = ArrayList<LineChange>()
        val theirs = ArrayList<LineChange>()
    }

    private fun groups(ours: List<LineChange>, others: List<LineChange>, frontmatter: Int): List<Group> {
        // El frontmatter es una sola cosa: dos claves iguales en sitios distintos lo romperían.
        val whole = ours.any { it.oldStart < frontmatter } && others.any { it.oldStart < frontmatter }
        val groups = ArrayList<Group>()
        val all = ours.map { it to true } + others.map { it to false }
        for ((change, isMine) in all.sortedWith(compareBy({ it.first.oldStart }, { it.first.oldEnd }))) {
            val last = groups.lastOrNull()
            val inside = whole && change.oldStart < frontmatter && last != null
            val group = if (last != null && (change.oldStart <= last.end || inside)) last else Group(change.oldStart, change.oldEnd).also { groups += it }
            group.end = maxOf(group.end, change.oldEnd)
            (if (isMine) group.mine else group.theirs) += change
        }
        // Entero, menos las rayas: así se puede comparar clave por clave.
        val inside = groups.firstOrNull()?.takeIf { whole && it.start >= 1 && it.end < frontmatter }
        if (inside != null) {
            inside.frontmatter = true
            inside.start = 1
            inside.end = frontmatter - 1
        }
        return groups
    }

    private fun sameStart(a: List<String>, b: List<String>): Int {
        var n = 0
        while (n < a.size && n < b.size && a[n] == b[n]) n++
        return n
    }

    /** Si los dos solo agregaron al final de la nota. */
    private fun bothAppend(group: Group, old: List<String>): Boolean {
        val end = if (old.last().isEmpty()) old.size - 1 else old.size
        // El renglón vacío tras el último salto no dice nada: escribir en él también es agregar.
        return group.start >= end
    }

    /** Cuántos renglones son el frontmatter, con sus `---`. */
    private fun frontmatter(base: NoteLines): Int {
        val split = Frontmatter.split(base.text) ?: return 0
        return base.text.substring(0, split.body).count { it == '\n' }
    }
}
