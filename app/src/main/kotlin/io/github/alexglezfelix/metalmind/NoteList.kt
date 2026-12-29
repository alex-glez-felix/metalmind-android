package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.HomeNotes
import io.github.alexglezfelix.metalmind.core.NoteRow
import io.github.alexglezfelix.metalmind.core.NoteSource
import io.github.alexglezfelix.metalmind.core.Place
import io.github.alexglezfelix.metalmind.core.RelativeDate
import io.github.alexglezfelix.metalmind.core.SyncConflict
import java.time.ZonedDateTime

/** Para que el botón + no tape la última nota. */
private val BELOW_LIST = 88.dp

/** Las notas de [place], o por qué no hay ninguna. */
@Composable
fun NoteList(
    place: Place,
    notes: HomeNotes?,
    vault: VaultState,
    pinned: List<String>,
    opened: String?,
    onOpen: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onTrash: (NoteRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (notes == null || notes.pinned.isEmpty() && notes.recent.isEmpty()) {
        NoNotes(place, vault, modifier)
        return
    }
    // Con cada lectura del vault, las fechas se vuelven a decir desde ahora.
    val now = remember(notes, vault.refreshes) { ZonedDateTime.now() }

    val context = LocalContext.current
    val drafts by Editing.unsaved.collectAsState()
    val unsaved = remember(drafts) {
        val tree = VaultSettings(context).folder
        if (tree == null) emptySet() else drafts.mapNotNullTo(HashSet()) { Appending.id(tree, it) }
    }

    fun LazyListScope.rows(rows: List<NoteRow>) {
        items(rows, key = { "nota:${it.id}" }, contentType = { "nota" }) { note ->
            NoteItem(
                note = note,
                date = remember(note, now) { RelativeDate.of(note.modified, now) },
                pinned = note.path in pinned,
                opened = note.id == opened,
                unsaved = note.id in unsaved,
                onOpen = { onOpen(note.id) },
                onTogglePin = { onTogglePin(note.path) },
                onTrash = { onTrash(note) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }

    LazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = BELOW_LIST)) {
        // Siempre la misma clave arriba: la lista se queda con lo primero que se
        // ve, y lo que aparece encima (la primera fijada, una nota nueva) no saldría.
        item(key = "arriba") {
            Column {
                if (vault.readFailed) {
                    Text(
                        stringResource(R.string.home_read_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (notes.pinned.isNotEmpty()) SectionTitle(stringResource(R.string.pinned)) else NotesTitle(place, notes)
            }
        }
        rows(notes.pinned)
        if (notes.pinned.isNotEmpty() && notes.recent.isNotEmpty()) item(key = "notas") { NotesTitle(place, notes) }
        rows(notes.recent)
    }
}

@Composable
private fun NotesTitle(place: Place, notes: HomeNotes) {
    val count = notes.recent.size
    SectionTitle(
        if (place == Place.Home) stringResource(R.string.recent) else pluralStringResource(R.plurals.notes, count, count),
    )
}

/** El título de una parte de una lista, también en Ajustes. */
@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteItem(
    note: NoteRow,
    date: String,
    pinned: Boolean,
    opened: Boolean,
    unsaved: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onTrash: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val pinLabel = stringResource(if (pinned) R.string.unpin else R.string.pin)
    Box {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(if (opened) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .combinedClickable(
                    onClick = onOpen,
                    onLongClickLabel = stringResource(R.string.note_options),
                    onLongClick = { menu = true },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    note.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (pinned) {
                    Icon(
                        painterResource(R.drawable.ic_pin),
                        contentDescription = stringResource(R.string.pinned_note),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (unsaved) {
                Text(
                    stringResource(R.string.daily_unsaved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (remember(note.path) { SyncConflict.of(note.path) != null }) {
                Text(
                    stringResource(R.string.conflict_copy),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (note.excerpt.isNotEmpty()) {
                Text(
                    note.excerpt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NoteOrigin(note.folder, date)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(pinLabel) },
                leadingIcon = {
                    Icon(painterResource(if (pinned) R.drawable.ic_pin else R.drawable.ic_pin_outline), contentDescription = null)
                },
                onClick = {
                    menu = false
                    onTogglePin()
                },
            )
            TrashMenuItem {
                menu = false
                onTrash()
            }
        }
    }
}

/** Mandar una nota a la papelera, en el menú de una lista o de la nota abierta. */
@Composable
fun TrashMenuItem(onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.trash)) },
        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
        onClick = onClick,
    )
}

/** La carpeta y la fecha. Si no caben, se recorta la carpeta. */
@Composable
private fun NoteOrigin(folder: String, date: String) {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row {
        if (folder.isNotEmpty()) {
            Text(folder, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (date.isNotEmpty()) Text(" · ", style = style, color = color)
        }
        Text(date, style = style, color = color, maxLines = 1)
    }
}

@Composable
private fun NoNotes(place: Place, vault: VaultState, modifier: Modifier) {
    val empty = vault.index?.noteCount == 0
    val (title, explain) = when {
        vault.index == null || empty && vault.reading -> R.string.search_reading to R.string.home_reading_explain
        empty && vault.readFailed -> R.string.search_read_failed to R.string.home_read_failed_explain
        empty -> R.string.home_empty to R.string.home_empty_explain
        else -> when ((place as? Place.Notes)?.source) {
            // Todavía se están juntando las notas de la lista.
            null -> null to null
            NoteSource.Inbox -> R.string.inbox_empty to R.string.inbox_empty_explain
            is NoteSource.Tagged -> R.string.tag_empty to null
            is NoteSource.InFolder -> R.string.folder_empty to null
        }
    }
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (title == R.string.search_reading) CircularProgressIndicator(Modifier.size(32.dp))
        if (title != null) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        if (explain != null) {
            Text(
                stringResource(explain),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
