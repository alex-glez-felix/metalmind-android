package io.github.alexglezfelix.metalmind

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import io.github.alexglezfelix.metalmind.core.NoteEdit
import io.github.alexglezfelix.metalmind.core.SaveResult
import io.github.alexglezfelix.metalmind.core.TaskBox
import io.github.alexglezfelix.metalmind.core.TaskMark
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Las casillas de una nota abierta. Una tocada se ve cambiada enseguida, y se
 * escribe por detrás, de a una y en orden; si no se pudo, vuelve a como estaba.
 */
@Stable
class TaskToggles(@Volatile private var text: String) {
    /** Lo que se ve distinto que en el texto que se está mostrando, por renglón. */
    private val shown = mutableStateMapOf<Int, Boolean>()

    /** Cuántas faltan por escribirse. */
    private var pending = 0

    /** El texto de lo que se está mostrando. */
    private var latest = text

    fun isChecked(box: TaskBox): Boolean = shown[box.line] ?: box.checked

    /**
     * Se muestra la nota como [now]. Los toques parten de este texto y no del
     * más nuevo del índice: de ahí salen los renglones de las casillas que se
     * ven. Con toques por escribir, todavía puede decir lo de antes.
     */
    fun read(now: String) {
        latest = now
        if (pending > 0) return
        text = now
        shown.clear()
    }

    /** Cambia la casilla en la nota [uri]; [onDone] recibe qué decir si no se pudo. */
    fun toggle(context: Context, uri: String, box: TaskBox, onDone: (String?) -> Unit) {
        val checked = isChecked(box)
        shown[box.line] = !checked
        pending++
        Editing.scope.launch {
            // Al llegar su turno, la nota ya tiene los toques de antes.
            val problem = withContext(NonCancellable + Editing.disk) { write(context, uri, TaskMark(box.line, box.column, checked)) }
            pending--
            if (problem != null) shown.remove(box.line)
            // Si no se pudo, a partir de lo que se ve; si sí, eso puede venir atrás todavía.
            if (pending == 0 && (problem != null || latest == text)) read(latest)
            onDone(problem)
        }
    }

    private fun write(context: Context, uri: String, mark: TaskMark): String? = try {
        when (val result = Editing.get(context).change(uri, NoteEdit.Check(text, mark))) {
            SaveResult.Saved, SaveResult.Same -> {
                text = mark.toggle(text) ?: text
                null
            }
            is SaveResult.NotEditable -> notEditable(context, result.reason)
            SaveResult.Gone -> context.getString(R.string.note_gone)
            SaveResult.Changed, is SaveResult.Unresolved, is SaveResult.Conflict, is SaveResult.Unfinished -> context.getString(R.string.task_changed)
        }
    } catch (e: IOException) {
        context.getString(R.string.error_write, e.message)
    }
}
