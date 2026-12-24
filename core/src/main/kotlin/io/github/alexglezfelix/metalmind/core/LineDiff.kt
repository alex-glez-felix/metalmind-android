package io.github.alexglezfelix.metalmind.core

/** Los renglones [oldStart] a [oldEnd] de antes pasaron a ser los [newStart] a [newEnd]. */
data class LineChange(val oldStart: Int, val oldEnd: Int, val newStart: Int, val newEnd: Int)

/** Qué renglones cambiaron, con el algoritmo de Myers. Entre dos cambios queda siempre alguno igual. */
object LineDiff {
    /**
     * Más diferencias que estas y lo que queda en medio cuenta como un solo
     * cambio: menos fino, pero sin perder nada ni quedarse sin memoria.
     */
    private const val MAX_DISTANCE = 1000

    fun changes(old: List<String>, new: List<String>): List<LineChange> {
        var head = 0
        while (head < old.size && head < new.size && old[head] == new[head]) head++
        var tail = 0
        while (tail < old.size - head && tail < new.size - head && old[old.size - 1 - tail] == new[new.size - 1 - tail]) tail++
        val oldEnd = old.size - tail
        val newEnd = new.size - tail
        if (head == oldEnd && head == newEnd) return emptyList()
        val whole = listOf(LineChange(head, oldEnd, head, newEnd))
        if (head == oldEnd || head == newEnd) return whole
        // Comparar números y no textos.
        val ids = HashMap<String, Int>()
        val a = IntArray(oldEnd - head) { ids.getOrPut(old[head + it]) { ids.size } }
        val b = IntArray(newEnd - head) { ids.getOrPut(new[head + it]) { ids.size } }
        return myers(a, b)?.map { LineChange(it.oldStart + head, it.oldEnd + head, it.newStart + head, it.newEnd + head) } ?: whole
    }

    private fun myers(a: IntArray, b: IntArray): List<LineChange>? {
        val max = minOf(a.size + b.size, MAX_DISTANCE)
        // Hasta dónde se llega en cada diagonal, con una copia por paso para volver.
        val reach = IntArray(2 * max + 3)
        val steps = ArrayList<IntArray>()
        val zero = max + 1
        for (d in 0..max) {
            for (k in -d..d step 2) {
                var x = if (k == -d || k != d && reach[zero + k - 1] < reach[zero + k + 1]) reach[zero + k + 1] else reach[zero + k - 1] + 1
                var y = x - k
                while (x < a.size && y < b.size && x >= 0 && y >= 0 && a[x] == b[y]) {
                    x++
                    y++
                }
                reach[zero + k] = x
                if (x >= a.size && y >= b.size) return walk(a, b, steps, d)
            }
            steps += reach.copyOfRange(zero - d, zero + d + 1)
        }
        return null
    }

    /** Del final al principio, los pasos que llevaron ahí. */
    private fun walk(a: IntArray, b: IntArray, steps: List<IntArray>, distance: Int): List<LineChange> {
        val changes = ArrayList<LineChange>()
        var x = a.size
        var y = b.size
        for (d in distance downTo 1) {
            val before = steps[d - 1]
            fun at(k: Int) = before.getOrElse(k + d - 1) { Int.MIN_VALUE }
            val k = x - y
            val from = if (k == -d || k != d && at(k - 1) < at(k + 1)) k + 1 else k - 1
            val px = at(from)
            val py = px - from
            // Un renglón quitado o uno puesto, y después los iguales.
            val (endX, endY) = if (from == k + 1) px to py + 1 else px + 1 to py
            val last = changes.lastOrNull()
            if (last != null && last.oldStart == endX && last.newStart == endY) {
                changes[changes.lastIndex] = LineChange(px, last.oldEnd, py, last.newEnd)
            } else {
                changes += LineChange(px, endX, py, endY)
            }
            x = px
            y = py
        }
        return changes.asReversed().toList()
    }
}
