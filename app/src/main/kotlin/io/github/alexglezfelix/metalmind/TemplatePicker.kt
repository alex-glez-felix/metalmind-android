package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.NewFile
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.NoteTitle
import io.github.alexglezfelix.metalmind.core.TagName
import io.github.alexglezfelix.metalmind.core.VaultIndex

/** El + de Inicio: tocarlo abre la captura vacía; mantenerlo pulsado, las plantillas. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NewNoteButton(onCapture: () -> Unit, onTemplates: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val shape = FloatingActionButtonDefaults.shape
    // FloatingActionButton no tiene pulsación larga: es el mismo aspecto con las dos.
    Surface(shape = shape, color = FloatingActionButtonDefaults.containerColor, shadowElevation = 6.dp) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(56.dp)
                .clip(shape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.template_choose),
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTemplates()
                    },
                    onClick = onCapture,
                ),
        ) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_note))
        }
    }
}

/**
 * Las plantillas del vault, para elegir una, con los tags que la piden. Sin
 * ninguna, dónde ponerlas. Con [onNone], también se puede no querer ninguna.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateSheet(
    index: VaultIndex?,
    reading: Boolean,
    folder: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    onNone: (() -> Unit)? = null,
) {
    val templates = remember(index, folder) { index?.let { NoteTemplate.list(it, folder) }.orEmpty() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetBars()
        SectionTitle(stringResource(R.string.templates))
        LazyColumn(Modifier.fillMaxWidth()) {
            if (onNone != null) {
                item {
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onNone).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text(stringResource(R.string.daily_template_none), style = MaterialTheme.typography.bodyLarge) }
                }
            }
            items(templates, key = { it.id }) { template ->
                val asking = remember(index, template) { index?.tagsAskingFor(template.name).orEmpty() }
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(template.name) }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        template.name.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val inside = template.name.substringBeforeLast('/', "")
                    val asked = if (asking.isEmpty()) {
                        ""
                    } else {
                        pluralStringResource(R.plurals.template_asked_by, asking.size, asking.joinToString(", ") { "#$it" })
                    }
                    if (inside.isNotEmpty() || asked.isNotEmpty()) {
                        Text(
                            listOf(inside, asked).filter { it.isNotEmpty() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (templates.isEmpty()) {
                item {
                    if (index == null || reading) {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(32.dp))
                        }
                    } else {
                        Text(
                            stringResource(R.string.templates_empty, folder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Pide el nombre de la nota: el de su archivo y lo que llena `{{title}}`. */
@Composable
fun NoteNameDialog(template: String, index: VaultIndex, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    TextPrompt(
        title = template.substringAfterLast('/'),
        label = stringResource(R.string.note_name),
        action = stringResource(R.string.use_template),
        initial = "",
        check = { nameCheck(NoteTitle.problem(NoteTitle.clean(it), index), R.string.name_taken) },
        onDone = { onDone(NoteTitle.clean(it)) },
        onDismiss = onDismiss,
    )
}

/** Pide el nombre de una plantilla nueva. */
@Composable
fun NewTemplateDialog(index: VaultIndex, folder: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    TextPrompt(
        title = stringResource(R.string.template_new),
        label = stringResource(R.string.template_name),
        action = stringResource(R.string.template_write),
        initial = "",
        check = { nameCheck(NoteTitle.problem(NoteTitle.clean(it), index, folder), R.string.template_taken) },
        onDone = { onDone(NoteTitle.clean(it)) },
        onDismiss = onDismiss,
    )
}

/**
 * Pide el nombre de un tag nuevo. Si ya existe, con otras mayúsculas o como
 * alias, lo dice y el botón lleva a él ([onGo]).
 */
@Composable
fun NewTagDialog(index: VaultIndex, onCreate: (String) -> Unit, onCustomize: (String) -> Unit, onGo: (String) -> Unit, onDismiss: () -> Unit) {
    fun name(text: String) = text.trim().removePrefix("#")
    TextPrompt(
        title = stringResource(R.string.tag_new),
        label = stringResource(R.string.tag_name),
        action = stringResource(R.string.create),
        initial = "",
        capitalization = KeyboardCapitalization.None,
        check = { text ->
            val name = name(text)
            val known = remember(name, index) { if (name.isEmpty()) null else index.knownTag(name) }
            when {
                name.isEmpty() -> PromptCheck(enabled = false)
                !TagName.isValid(name) -> PromptCheck(enabled = false, stringResource(R.string.tag_invalid))
                known == null ->
                    PromptCheck(enabled = true, if (NewFile.reservedInWindows(name)) stringResource(R.string.tag_windows) else null)
                TagName.key(known) == TagName.key(name) ->
                    PromptCheck(enabled = true, stringResource(R.string.tag_exists, known), stringResource(R.string.tag_go, known))
                else -> PromptCheck(enabled = true, stringResource(R.string.tag_is_alias, name, known), stringResource(R.string.tag_go, known))
            }
        },
        onDone = { text -> index.knownTag(name(text))?.let(onGo) ?: onCreate(name(text)) },
        onDismiss = onDismiss,
        // Con el nombre basta; esto es para quien quiera lo demás de una vez.
        more = PromptMore(stringResource(R.string.tag_customize_new)) { text -> onCustomize(name(text)) },
    )
}

@Composable
private fun nameCheck(problem: NoteTitle.Problem?, taken: Int): PromptCheck = when (problem) {
    null -> PromptCheck(enabled = true)
    // Todavía no se escribe nada: no es un error, solo no se puede seguir.
    NoteTitle.Problem.Empty -> PromptCheck(enabled = false)
    NoteTitle.Problem.Hidden -> PromptCheck(enabled = false, stringResource(R.string.name_hidden))
    NoteTitle.Problem.Characters ->
        PromptCheck(enabled = false, stringResource(R.string.name_characters, NoteTitle.FORBIDDEN.toList().joinToString(" ")))
    NoteTitle.Problem.TooLong -> PromptCheck(enabled = false, stringResource(R.string.name_too_long))
    NoteTitle.Problem.Taken -> PromptCheck(enabled = false, stringResource(taken))
}

/** Si se puede seguir con lo escrito, qué hay que decir y, si cambia, qué hace el botón. */
class PromptCheck(val enabled: Boolean, val message: String? = null, val action: String? = null)

/** Otra forma de seguir con lo escrito, con las mismas condiciones. */
class PromptMore(val label: String, val onClick: (String) -> Unit)

/**
 * Un diálogo con un solo campo y el teclado arriba. [check] dice, con cada
 * tecla, si se puede seguir con lo escrito.
 */
@Composable
fun TextPrompt(
    title: String,
    label: String,
    action: String,
    initial: String,
    check: @Composable (String) -> PromptCheck,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    more: PromptMore? = null,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val checked = check(field.text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                label = { Text(label) },
                singleLine = true,
                isError = !checked.enabled && checked.message != null,
                supportingText = checked.message?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(capitalization = capitalization, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (checked.enabled) onDone(field.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onDone(field.text) }, enabled = checked.enabled) { Text(checked.action ?: action) }
        },
        dismissButton = {
            if (more != null) TextButton(onClick = { more.onClick(field.text) }, enabled = checked.enabled) { Text(more.label) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
