package io.github.alexglezfelix.metalmind.core

/** Un lugar que cambió distinto en los dos lados. */
data class MergeConflict(val mine: List<String>, val theirs: List<String>)

enum class MergeChoice { Mine, Theirs, Both }

/**
 * Lo escrito en el teléfono puesto en la nota como esté ahora (docs/edicion.md
 * §8). Se juntan solo los cambios que no se tocan: entre los de un lado y los
 * del otro tiene que quedar algún renglón igual.
 */
class MergedNote internal constructor(private val bom: Boolean, private val parts: List<Part>) {
    internal sealed interface Part {
        class Lines(val lines: List<NoteLine?>, val texts: List<String>) : Part
        class Conflict(val mine: Lines, val theirs: Lines) : Part
    }

    val conflicts: List<MergeConflict> = parts.filterIsInstance<Part.Conflict>().map { MergeConflict(it.mine.texts, it.theirs.texts) }

    /** La nota, con lo que se eligió para cada uno de [conflicts]. */
    fun bytes(choices: List<MergeChoice> = emptyList()): ByteArray {
        require(choices.size == conflicts.size) { "${conflicts.size} choques y ${choices.size} respuestas" }
        val left = choices.iterator()
        val chosen = parts.flatMap { part ->
            when (part) {
                is Part.Lines -> listOf(part)
                is Part.Conflict -> when (left.next()) {
                    MergeChoice.Mine -> listOf(part.mine)
                    MergeChoice.Theirs -> listOf(part.theirs)
                    MergeChoice.Both -> listOf(part.mine, part.theirs)
                }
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
        return NoteLines(bom, texts.mapIndexed { i, text -> NoteLine(text, if (i == texts.lastIndex) "" else ends[i]!!) }).bytes()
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
        val here = mine.split('\n')
        val there = theirs.lines.map { it.text }
        val ours = LineDiff.changes(old, here)
        val others = LineDiff.changes(old, there)

        val parts = ArrayList<MergedNote.Part>()
        fun lines(from: Int, to: Int) = MergedNote.Part.Lines(theirs.lines.subList(from, to), there.subList(from, to))
        fun typed(from: Int, to: Int) = here.subList(from, to).let { MergedNote.Part.Lines(List(it.size) { null }, it) }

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
                ask -> parts += MergedNote.Part.Conflict(typed, arrived)
                group.theirs.isEmpty() -> parts += typed
                bothAppend(group, old) -> {
                    // Lo de fuera y después lo de aquí, como agregar al final.
                    val first = if (arrived.texts.size > 1 && arrived.texts.last().isEmpty() && group.end == old.size) {
                        lines(theirsAt, theirsEnd - 1)
                    } else {
                        arrived
                    }
                    parts += first
                    parts += typed
                }
                else -> parts += MergedNote.Part.Conflict(typed, arrived)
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
        return groups
    }

    /** Si los dos solo agregaron al final de la nota. */
    private fun bothAppend(group: Group, old: List<String>): Boolean {
        if (group.start != group.end) return false
        return group.end == old.size || group.end == old.size - 1 && old.last().isEmpty()
    }

    /** Cuántos renglones son el frontmatter, con sus `---`. */
    private fun frontmatter(base: NoteLines): Int {
        val split = Frontmatter.split(base.text) ?: return 0
        return base.text.substring(0, split.body).count { it == '\n' }
    }
}
