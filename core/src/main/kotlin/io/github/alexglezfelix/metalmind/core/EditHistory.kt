package io.github.alexglezfelix.metalmind.core

/**
 * Lo que se puede deshacer y rehacer en el editor. Se le dice cada cambio del
 * texto con [edited] y da el que lo revierte. Lo que se escribe seguido se
 * deshace por palabras.
 */
class EditHistory {
    /** En [at], [removed] pasó a ser [inserted]. */
    private class Change(val at: Int, val removed: String, val inserted: String) {
        val size get() = removed.length + inserted.length
    }

    /** Cambios que se deshacen juntos, en orden. */
    private class Step(val changes: ArrayDeque<Change>, var time: Long, var typing: Boolean)

    private val done = ArrayDeque<Step>()
    private val undone = ArrayDeque<Step>()
    private var size = 0

    val canUndo: Boolean get() = done.isNotEmpty()
    val canRedo: Boolean get() = undone.isNotEmpty()

    /**
     * En [at], [removed] pasó a ser [inserted], a las [time] (ms). Con [joined]
     * es parte del cambio anterior, como la viñeta que sigue a un Enter.
     */
    fun edited(at: Int, removed: String, inserted: String, time: Long, joined: Boolean = false) {
        // El teclado cambia la palabra entera en cada letra: solo lo distinto.
        var head = 0
        val shorter = minOf(removed.length, inserted.length)
        while (head < shorter && removed[head] == inserted[head]) head++
        var tail = 0
        while (tail < shorter - head && removed[removed.length - 1 - tail] == inserted[inserted.length - 1 - tail]) tail++
        val change = Change(at + head, removed.substring(head, removed.length - tail), inserted.substring(head, inserted.length - tail))
        if (change.size == 0) return
        undone.clear()
        val last = done.lastOrNull()
        if (last != null && (joined || follows(last, change, time))) {
            last.changes += change
            last.time = time
        } else {
            done += Step(ArrayDeque(listOf(change)), time, change.inserted.length <= 1 && change.removed.length <= 1)
        }
        size += change.size
        // Lo más viejo se olvida; el último cambio, por grande que sea, no.
        while (done.size > 1 && (done.size > MAX_STEPS || size > MAX_CHARS)) size -= done.removeFirst().changes.sumOf { it.size }
    }

    /** Si [change] sigue escribiendo o borrando lo mismo que [step]. */
    private fun follows(step: Step, change: Change, time: Long): Boolean {
        val before = step.changes.last()
        if (!step.typing || time - step.time > PAUSE_MS) return false
        return when {
            change.removed.isEmpty() && before.removed.isEmpty() ->
                change.inserted.length == 1 && change.at == before.at + before.inserted.length &&
                    // Una palabra nueva empieza otro paso.
                    !(before.inserted.last().isWhitespace() && !change.inserted[0].isWhitespace()) && change.inserted[0] != '\n'
            change.inserted.isEmpty() && before.inserted.isEmpty() ->
                change.removed.length == 1 && (change.at == before.at || change.at == before.at - 1)
            else -> false
        }
    }

    /** Los cambios que deshacen lo último, para aplicar en orden; vacío si no hay nada. */
    fun undo(): List<LocalEdit> {
        val step = done.removeLastOrNull() ?: return emptyList()
        undone += step
        size -= step.changes.sumOf { it.size }
        return step.changes.reversed().map { edit(it.at, it.inserted, it.removed) }
    }

    /** Los que rehacen lo último que se deshizo. */
    fun redo(): List<LocalEdit> {
        val step = undone.removeLastOrNull() ?: return emptyList()
        // Seguir escribiendo después empieza otro paso.
        step.typing = false
        done += step
        size += step.changes.sumOf { it.size }
        return step.changes.map { edit(it.at, it.removed, it.inserted) }
    }

    fun clear() {
        done.clear()
        undone.clear()
        size = 0
    }

    private fun edit(at: Int, old: String, new: String) = LocalEdit(at, at + old.length, new, at + new.length, at + new.length)

    private companion object {
        const val MAX_STEPS = 500
        const val MAX_CHARS = 2_000_000
        const val PAUSE_MS = 2_000L
    }
}
