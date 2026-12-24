package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.NoteDraft
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * Lo escrito en una nota que ya no está: no hay dónde abrirlo, así que se
 * pregunta en Inicio. No se revive sola: pudieron borrarla a propósito. Al
 * elegir otra carpeta, lo de las notas que también están en ella las sigue; de
 * las demás se avisa una vez.
 */
@Composable
fun OrphanDrafts(tree: Uri, vault: VaultState, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unsaved by Editing.unsaved.collectAsState()
    val seen = remember(tree) { SeenElsewhere(context, tree) }
    var later by remember { mutableStateOf(emptySet<String>()) }
    // Solo con el vault recién leído: el índice de la caché puede no conocer una nota nueva.
    val index = vault.index?.takeIf { !vault.reading && !vault.readFailed } ?: return
    var brought by remember(tree) { mutableStateOf(false) }
    LaunchedEffect(tree) {
        Editing.bring(context, tree) { index.note(it) != null }
        brought = true
    }
    if (!brought) return
    val note = unsaved.firstOrNull { note ->
        val id = Appending.id(tree, note)
        note !in later && if (id == null) note !in seen else index.note(id) == null
    } ?: return
    val other = Appending.id(tree, note) == null
    fun leave() {
        if (other) seen += note
        later = later + note
    }
    var draft by remember { mutableStateOf<NoteDraft?>(null) }
    LaunchedEffect(note) { draft = Editing.draft(context, note) }
    val lost = draft?.takeIf { it.note == note } ?: return
    val saved = stringResource(R.string.saved)
    val failed = stringResource(R.string.error_write)
    val notForgotten = stringResource(R.string.editor_discard_failed)
    AlertDialog(
        onDismissRequest = { leave() },
        title = { Text(stringResource(if (other) R.string.orphan_other_title else R.string.orphan_title)) },
        text = {
            Column {
                Text(stringResource(if (other) R.string.orphan_other_explain else R.string.orphan_explain, Appending.path(tree, note).removeSuffix(".md")))
                SelectionContainer(Modifier.padding(top = 12.dp).heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    Text(lost.text.take(PREVIEW), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        val message = try {
                            // Si todavía está abierta en el editor, lo de ahí es lo último, y se cierra.
                            val live = Editing.session(note)
                            val name = live?.saveApart(context, tree) ?: Editing.saveApart(context, tree, lost)
                            live?.let(Editing::close)
                            vault.refresh()
                            saved.format(name)
                        } catch (e: IOException) {
                            failed.format(e.message)
                        }
                        // Si no se pudo olvidar o guardar, que no pregunte otra vez enseguida.
                        leave()
                        snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
                    }
                },
            ) { Text(stringResource(R.string.orphan_save)) }
        },
        dismissButton = {
            TextButton(onClick = {
                    scope.launch {
                        try {
                            val live = Editing.session(note)
                            live?.discard() ?: Editing.forget(context, note)
                            live?.let(Editing::close)
                        } catch (_: IOException) {
                            leave()
                            snackbar.showSnackbar(notForgotten, duration = SnackbarDuration.Long)
                        }
                    }
                }) { Text(stringResource(R.string.append_lost_forget)) }
        },
    )
}

/** De qué notas de otras carpetas ya se avisó estando en [tree]: preguntar cada vez que se abre la app cansaría. */
private class SeenElsewhere(context: Context, private val tree: Uri) {
    private val prefs = context.getSharedPreferences("borradores", Context.MODE_PRIVATE)

    operator fun contains(note: String) = note in prefs.getStringSet(tree.toString(), null).orEmpty()

    operator fun plusAssign(note: String) =
        prefs.edit().putStringSet(tree.toString(), prefs.getStringSet(tree.toString(), null).orEmpty() + note).apply()
}

/** Lo que se enseña de una nota larga: basta para reconocerla. */
private const val PREVIEW = 5_000
