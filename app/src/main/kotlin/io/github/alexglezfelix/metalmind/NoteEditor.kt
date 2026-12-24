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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteEditing
import java.io.IOException
import kotlinx.coroutines.withContext

/** Si la nota abierta se está editando, y con qué. */
@Stable
class NoteEditorState {
    var session by mutableStateOf<EditorSession?>(null)
        private set

    /** Lo que tarda una nota larga en llegar al campo. */
    var opening by mutableStateOf(false)
        private set
    internal var looked = false

    /** Abre [uri] con el cursor en [cursor]; si ya tenía algo escrito, donde se dejó. Devuelve por qué no se pudo. */
    suspend fun open(context: Context, uri: String, cursor: (String) -> Int): String? {
        if (session != null || opening) return null
        opening = true
        try {
            val editing = Editing.get(context)
            return when (val opened = withContext(Editing.disk) { editing.open(uri) }) {
                null -> context.getString(R.string.note_gone)
                is NoteEditing.Opened.NotEditable -> notEditable(context, opened.reason)
                is NoteEditing.Opened.Draft -> {
                    val draft = opened.draft
                    val at = if (opened.unsaved) draft.cursor else cursor(draft.text)
                    session = EditorSession(editing, NoteDraft(draft.note, draft.base, draft.text, at, draft.ask), opened.unsaved)
                    null
                }
            }
        } catch (e: IOException) {
            return context.getString(R.string.editor_open_failed, e.message)
        } finally {
            opening = false
        }
    }

    fun close() {
        session = null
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
        if (uri in Editing.unsaved.value) state.open(context, uri) { 0 }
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
