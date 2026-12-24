package io.github.alexglezfelix.metalmind

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.MergeChoice
import io.github.alexglezfelix.metalmind.core.MergeConflict

/**
 * Lo que cambió distinto aquí y en otro equipo, solo esos lugares: lo demás ya
 * está junto. Hasta tocar guardar, el archivo sigue como llegó y lo escrito, en
 * borrador. [onLater] vuelve al editor; [onSeparate] deja lo de aquí como otra nota.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictScreen(
    conflict: EditorResult.Conflict,
    title: String,
    saving: Boolean,
    snackbar: SnackbarHostState,
    onSave: (List<MergeChoice>) -> Unit,
    onLater: () -> Unit,
    onSeparate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val places = conflict.merged.conflicts
    // Las dos, de entrada: es la que no pierde nada.
    val choices = remember(conflict) { mutableStateListOf(*Array(places.size) { MergeChoice.Both }) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    BackHandler(onBack = onLater)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onLater) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Button(onClick = { onSave(choices.toList()) }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.merge_save))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onSeparate, enabled = !saving) { Text(stringResource(R.string.merge_separate)) }
                        TextButton(onClick = onLater) { Text(stringResource(R.string.merge_later)) }
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        pluralStringResource(R.plurals.merge_places, places.size, places.size),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        stringResource(R.string.merge_explain),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(places) { n, place -> Place(place, choices[n], onChoose = { choices[n] = it }) }
        }
    }
}

@Composable
private fun Place(place: MergeConflict, chosen: MergeChoice, onChoose: (MergeChoice) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(vertical = 8.dp),
    ) {
        // Tras separar una mezcla también se pregunta por lo que cambió un solo lado.
        Side(stringResource(if (place.mine == place.base) R.string.merge_mine_same else R.string.merge_mine), place.mine)
        Side(stringResource(if (place.theirs == place.base) R.string.merge_theirs_same else R.string.merge_theirs), place.theirs)
        Column(Modifier.selectableGroup()) {
            for (choice in listOf(MergeChoice.Both, MergeChoice.Mine, MergeChoice.Theirs)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = choice == chosen, role = Role.RadioButton, onClick = { onChoose(choice) })
                        .padding(horizontal = 16.dp),
                ) {
                    RadioButton(selected = choice == chosen, onClick = null)
                    Text(
                        stringResource(
                            when (choice) {
                                MergeChoice.Both -> R.string.merge_choose_both
                                MergeChoice.Mine -> R.string.merge_choose_mine
                                MergeChoice.Theirs -> R.string.merge_choose_theirs
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Side(label: String, lines: List<String>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        val blank = lines.all { it.isBlank() }
        Text(
            when {
                lines.isEmpty() -> stringResource(R.string.merge_removed)
                blank -> stringResource(R.string.merge_blank)
                else -> lines.joinToString("\n")
            },
            style = MaterialTheme.typography.bodyLarge,
            fontStyle = if (blank) FontStyle.Italic else null,
            // Un cambio enorme: aquí basta con reconocerlo.
            maxLines = 20,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
