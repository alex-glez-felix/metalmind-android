package io.github.alexglezfelix.metalmind

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteEditing
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Si la nota abierta se está editando, y con qué. */
@Stable
class NoteEditorState {
    private var held by mutableStateOf<EditorSession?>(null)

    /** La nota abierta; `null` también si se la llevó otra pantalla, que la abrió después. */
    val session: EditorSession? get() = held?.takeIf { it.owner === this }

    /** Si se la llevó otra pantalla. */
    internal val taken: Boolean get() = held != null && session == null

    /** Lo que tarda una nota larga en llegar al campo. */
    var opening by mutableStateOf(false)
        private set
    internal var looked = false

    /** Abre [uri] con el cursor en [cursor]; si ya tenía algo escrito, donde se dejó. Devuelve por qué no se pudo. */
    suspend fun open(context: Context, uri: String, cursor: (String) -> Int): String? {
        if (session != null || opening) return null
        // Abierta en otra pantalla, o sin haber podido guardarla en ningún lado: sigue tal cual.
        Editing.session(uri)?.let { return take(it) }
        opening = true
        try {
            val editing = Editing.get(context)
            return when (val opened = withContext(Editing.disk) { editing.open(uri) }) {
                null -> context.getString(R.string.note_gone)
                is NoteEditing.Opened.NotEditable -> notEditable(context, opened.reason)
                is NoteEditing.Opened.Draft -> {
                    val draft = opened.draft
                    val at = if (opened.unsaved) draft.cursor else cursor(draft.text)
                    take(
                        // Otra pantalla pudo abrirla mientras tanto.
                        Editing.session(uri)
                            ?: EditorSession(editing, NoteDraft(draft.note, draft.base, draft.text, at, draft.ask, draft.version), opened.unsaved),
                    )
                }
            }
        } catch (e: IOException) {
            return context.getString(R.string.editor_open_failed, e.message)
        } finally {
            opening = false
        }
    }

    private fun take(session: EditorSession): String? {
        Editing.hold(session)
        session.owner = this
        held = session
        return null
    }

    /** Deja de enseñarla. */
    fun close() {
        val session = session
        held = null
        if (session == null) return
        session.owner = null
        Editing.release(session)
    }
}

/** El editor de la nota [uri]. Una con algo sin guardar se abre ya en él, donde se dejó. */
@Composable
fun rememberNoteEditorState(uri: String?): NoteEditorState {
    val context = LocalContext.current
    val state = remember(uri) { NoteEditorState() }
    LaunchedEffect(state) {
        if (uri == null || state.looked) return@LaunchedEffect
        state.looked = true
        Editing.lookAgain(context)
        if (uri in Editing.unsaved.value || Editing.session(uri)?.onlyHere == true) state.open(context, uri) { 0 }
    }
    // Tras separar una mezcla con el editor ya cerrado.
    val wanted by Editing.wanted.collectAsState()
    LaunchedEffect(state, wanted) {
        val asked = wanted
        if (uri == null || asked?.note != uri) return@LaunchedEffect
        state.open(context, uri) { 0 }
        if (asked.resolve) Editing.resolving.value = uri
        // Al final: al cambiar, esto se cancela.
        Editing.wanted.value = null
    }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (uri == null || !state.taken) return@LifecycleEventEffect
        // La otra pantalla pudo dejar algo sin guardar.
        scope.launch {
            Editing.lookAgain(context)
            val live = Editing.session(uri)
            if (live?.owner == null && (uri in Editing.unsaved.value || live?.onlyHere == true)) state.open(context, uri) { 0 }
        }
    }
    return state
}

/** Los botones de una nota abierta: editarla, que es lo principal, y agregar al final. */
@Composable
fun EditButtons(onEdit: () -> Unit, onAppend: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SmallFloatingActionButton(onClick = onAppend) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.append))
        }
        FloatingActionButton(onClick = onEdit) {
            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.edit))
        }
    }
}

/** Por qué no se puede escribir todavía en una nota que ya existe, y a dónde ir. */
@Composable
fun EditingOffDialog(onSettings: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_off)) },
        text = { Text(stringResource(R.string.edit_off_explain)) },
        confirmButton = { TextButton(onClick = onSettings) { Text(stringResource(R.string.edit_off_settings)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) } },
    )
}
