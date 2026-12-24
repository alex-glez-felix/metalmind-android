package io.github.alexglezfelix.metalmind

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
 * pregunta en Inicio. No se revive sola: pudieron borrarla a propósito.
 */
@Composable
fun OrphanDrafts(tree: Uri, vault: VaultState, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unsaved by Editing.unsaved.collectAsState()
    var later by remember { mutableStateOf(emptySet<String>()) }
    // Solo con el vault recién leído: el índice de la caché puede no conocer una nota nueva.
    val index = vault.index?.takeIf { !vault.reading && !vault.readFailed } ?: return
    val note = unsaved.firstOrNull { it !in later && Appending.id(tree, it)?.let(index::note) == null && Appending.id(tree, it) != null } ?: return
    var draft by remember { mutableStateOf<NoteDraft?>(null) }
    LaunchedEffect(note) { draft = Editing.draft(context, note) }
    val lost = draft?.takeIf { it.note == note } ?: return
    val saved = stringResource(R.string.saved)
    val failed = stringResource(R.string.error_write)
    AlertDialog(
        onDismissRequest = { later = later + note },
        title = { Text(stringResource(R.string.orphan_title)) },
        text = {
            Column {
                Text(stringResource(R.string.orphan_explain, Appending.path(tree, note).removeSuffix(".md")))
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
                            saved.format(Editing.saveApart(context, tree, note, lost.text)).also { vault.refresh() }
                        } catch (e: IOException) {
                            later = later + note
                            failed.format(e.message)
                        }
                        snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
                    }
                },
            ) { Text(stringResource(R.string.orphan_save)) }
        },
        dismissButton = {
            TextButton(onClick = { scope.launch { Editing.forget(context, note) } }) { Text(stringResource(R.string.append_lost_forget)) }
        },
    )
}

/** Lo que se enseña de una nota larga: basta para reconocerla. */
private const val PREVIEW = 5_000
