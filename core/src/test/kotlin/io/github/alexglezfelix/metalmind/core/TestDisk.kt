package io.github.alexglezfelix.metalmind.core

import java.io.File
import java.io.IOException

/** La nota de las pruebas. */
internal const val NOTE = "nota"

/** El proceso murió. No es una [IOException]: nadie la atrapa. */
internal class Killed : Error()

/**
 * El vault en memoria. Una nota abierta sigue siendo el mismo archivo
 * aunque su nombre pase a otro, como en Linux. [before] corre antes de
 * cada paso, y cada byte escrito es un paso.
 */
internal class Disk(var before: (step: Int) -> Unit = {}) : NoteFiles {
    class Inode(var bytes: ByteArray)

    val names = HashMap<String, Inode>()
    var steps = 0

    /** Cuántos pasos iban al cerrar la nota: reemplazarla hasta aquí tiene que notarse. */
    var closedAt = 0

    var text: String?
        get() = names[NOTE]?.let { String(it.bytes) }
        set(value) {
            if (value == null) names.remove(NOTE) else names[NOTE] = Inode(value.toByteArray())
        }

    /** Lo que puede medir la nota: más allá, el almacenamiento está lleno. */
    var capacity = Int.MAX_VALUE

    private fun step() = before(steps++)

    override fun read(note: String): ByteArray? {
        step()
        return names[note]?.bytes?.copyOf()
    }

    override fun open(note: String): NoteHandle? {
        step()
        val inode = names[note] ?: return null
        return object : NoteHandle {
            override fun read(): ByteArray {
                step()
                return inode.bytes.copyOf()
            }

            override fun write(at: Int, bytes: ByteArray) {
                for ((i, b) in bytes.withIndex()) {
                    step()
                    if (at + i >= capacity) throw IOException("ENOSPC")
                    if (at + i == inode.bytes.size) inode.bytes += b else inode.bytes[at + i] = b
                }
            }

            override fun truncate(size: Int) {
                step()
                inode.bytes = inode.bytes.copyOf(size)
            }

            override fun sync() = step()

            override fun close() {
                closedAt = steps
            }
        }
    }
}

/** Una anotación que también se corta, antes o después de cada cambio. */
internal class CutJournal(dir: File, private val disk: Disk) : EditJournal {
    private val journal = FileEditJournal(dir)

    private fun cut(change: () -> Unit) {
        disk.before(disk.steps++)
        change()
        disk.before(disk.steps++)
    }

    override fun put(edit: PendingEdit) = cut { journal.put(edit) }
    override fun get(note: String) = journal.get(note)
    override fun all() = journal.all()
    override fun remove(note: String) = cut { journal.remove(note) }
}
