package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.IconSearch
import io.github.alexglezfelix.metalmind.core.NewFile
import io.github.alexglezfelix.metalmind.core.NoteEdit
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.PageChange
import io.github.alexglezfelix.metalmind.core.SaveResult
import io.github.alexglezfelix.metalmind.core.TagColor
import io.github.alexglezfelix.metalmind.core.TagIcon
import io.github.alexglezfelix.metalmind.core.TagName
import io.github.alexglezfelix.metalmind.core.TagPage
import io.github.alexglezfelix.metalmind.core.TagPageEdit
import io.github.alexglezfelix.metalmind.core.VaultIndex
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Cómo salió guardar la página de un tag. */
private sealed interface TagSaved {
    data object Done : TagSaved

    /** Ese campo cambió por fuera, o la página apareció o se fue: hay que mirar otra vez. */
    data object Changed : TagSaved
    data class Failed(val message: String) : TagSaved
}

/**
 * El color, el ícono, los alias, los padres y la plantilla de [tag] (05-tags §7 de Metalmind).
 * Van en su página: si no tiene, se crea; si tiene, cambia solo lo que se tocó.
 * Con [creating], el tag es nuevo y se guarda aunque no se elija nada.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagScreen(
    tag: String,
    creating: Boolean,
    vault: VaultState,
    index: VaultIndex,
    tree: Uri,
    templatesFolder: String,
    onOpenPage: (id: String) -> Unit,
    onClose: (message: String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var details by remember(tag) { mutableStateOf(index.tagDetails(tag)) }
    val seen = details.page
    var color by remember(tag) { mutableStateOf(seen.color) }
    var icon by remember(tag) { mutableStateOf(seen.icon) }
    var aliases by remember(tag) { mutableStateOf(seen.aliases) }
    var parents by remember(tag) { mutableStateOf(seen.parents) }
    var template by remember(tag) { mutableStateOf(seen.template) }
    var choosingTemplate by remember { mutableStateOf(false) }
    // Lo escrito en un campo sin tocar el +: al guardar también cuenta.
    var newAlias by remember(tag) { mutableStateOf("") }
    var newParent by remember(tag) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var stale by remember { mutableStateOf(false) }
    LaunchedEffect(index) {
        if (!stale) return@LaunchedEffect
        // Lo que no se tocó aquí pasa a decir lo de ahora.
        val now = index.tagDetails(tag)
        if (color == seen.color) color = now.page.color
        if (icon == seen.icon) icon = now.page.icon
        if (aliases == seen.aliases) aliases = now.page.aliases
        if (parents == seen.parents) parents = now.page.parents
        if (template == seen.template) template = now.page.template
        details = now
        stale = false
    }

    fun aliasProblem(name: String): Boolean =
        !TagName.isValid(name) || TagName.key(name) == TagName.key(details.name) || index.aliasIssue(name, details.name)?.first == VaultIndex.AliasIssue.Taken

    fun parentProblem(name: String): Boolean = !TagName.isValid(name) || index.loopWith(details.name, listOf(name)).size == 2

    fun with(names: List<String>, typed: String, problem: (String) -> Boolean): List<String> {
        val name = typed.trim().removePrefix("#")
        return if (name.isEmpty() || problem(name) || names.any { TagName.key(it) == TagName.key(name) }) names else names + name
    }

    val allAliases = with(aliases, newAlias, ::aliasProblem)
    val allParents = with(parents, newParent, ::parentProblem)
    val changes = buildList {
        if (color != seen.color) add(PageChange.Color(color))
        if (icon != seen.icon) add(PageChange.Icon(icon))
        if (allAliases != seen.aliases) add(PageChange.Aliases(allAliases))
        if (allParents != seen.parents) add(PageChange.Parents(allParents))
        if (template != seen.template) add(PageChange.Template(template))
    }
    val saved = stringResource(R.string.tag_saved, details.name)
    val changed = stringResource(R.string.tag_page_changed)

    fun save() {
        saving = true
        scope.launch {
            val result = saveTagPage(context, tree, index.tagsFolder, details, changes)
            saving = false
            when (result) {
                TagSaved.Done -> {
                    vault.refresh()
                    onClose(saved)
                }
                TagSaved.Changed -> {
                    stale = true
                    vault.refresh()
                    snackbar.showSnackbar(changed, duration = SnackbarDuration.Long)
                }
                is TagSaved.Failed -> snackbar.showSnackbar(result.message, duration = SnackbarDuration.Long)
            }
        }
    }

    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (changes.isEmpty()) onClose(null) else leaving = true
    }
    // `{ leave() }` y no `::leave`: Compose da por iguales dos `::leave`, y Atrás no vería los cambios.
    BackHandler(onBack = { leave() })
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.tag_leave)) },
            confirmButton = { TextButton(onClick = { onClose(null) }) { Text(stringResource(R.string.editor_discard_confirm)) } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.tag_stay)) } },
        )
    }

    if (choosingTemplate) {
        TemplateSheet(
            index = index,
            reading = vault.reading,
            folder = templatesFolder,
            onPick = {
                choosingTemplate = false
                template = it
            },
            onDismiss = { choosingTemplate = false },
            onNone = {
                choosingTemplate = false
                template = null
            },
        )
    }

    val look = LocalLook.current
    val shownColor = look.tagColor(color)
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { leave() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TagMark(icon, shownColor ?: look.tagMark, Modifier.size(28.dp))
                        Text(details.name, color = shownColor ?: Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    IconButton(onClick = { save() }, enabled = !saving && details.editable && (creating || changes.isNotEmpty())) {
                        Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val page = details.pageId
            if (!details.editable && page != null) {
                Note(stringResource(R.string.tag_page_locked), error = true)
                TextButton(onClick = { onOpenPage(page) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.tag_page_open)) }
                return@Column
            }
            if (page == null) {
                Note(stringResource(R.string.tag_page_new, "${index.tagsFolder}/${details.name}.md"))
                if (NewFile.reservedInWindows(details.name)) Note(stringResource(R.string.tag_windows), error = true)
            }
            SectionTitle(stringResource(R.string.tag_color))
            ColorPicker(color, onPick = { color = it })
            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.tag_icon))
            IconPicker(icon, shownColor ?: MaterialTheme.colorScheme.onSurface, onPick = { icon = it })
            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.tag_aliases))
            Note(stringResource(R.string.tag_aliases_explain, details.name))
            TagNames(
                names = aliases,
                typed = newAlias,
                label = stringResource(R.string.tag_aliases_add),
                suggestions = emptyList(),
                notes = (allAliases - seen.aliases.toSet())
                    .filter { index.aliasIssue(it, details.name)?.first == VaultIndex.AliasIssue.Absorbs }
                    .map { stringResource(R.string.tag_alias_absorbs, it, details.name) },
                error = newAlias.trim().removePrefix("#").takeIf { it.isNotEmpty() }?.let { name ->
                    val issue = index.aliasIssue(name, details.name)
                    when {
                        !TagName.isValid(name) -> stringResource(R.string.tag_invalid)
                        TagName.key(name) == TagName.key(details.name) -> stringResource(R.string.tag_alias_itself)
                        issue?.first == VaultIndex.AliasIssue.Taken -> stringResource(R.string.tag_alias_taken, name, issue.second)
                        else -> null
                    }
                },
                onType = { newAlias = it },
                onAdd = {
                    aliases = with(aliases, it, ::aliasProblem)
                    newAlias = ""
                },
                onRemove = { aliases = aliases - it },
            )
            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.tag_parents))
            Note(stringResource(R.string.tag_parents_explain, details.name))
            val typedParent = newParent.trim().removePrefix("#")
            val loop = index.loopWith(details.name, allParents)
            TagNames(
                names = parents,
                typed = newParent,
                label = stringResource(R.string.tag_parents_add),
                notes = if (loop.isEmpty()) emptyList() else listOf(stringResource(R.string.tag_loop, loop.joinToString(" → "))),
                suggestions = remember(typedParent, parents, index) {
                    val taken = (parents + details.name).map(TagName::key).toSet()
                    index.suggestions(typedParent).map { it.name }.filter { TagName.key(it) !in taken && index.loopWith(details.name, listOf(it)).size != 2 }.take(8)
                },
                error = typedParent.takeIf { it.isNotEmpty() }?.let { name ->
                    when {
                        !TagName.isValid(name) -> stringResource(R.string.tag_invalid)
                        parentProblem(name) -> stringResource(R.string.tag_parent_itself)
                        else -> null
                    }
                },
                onType = { newParent = it },
                onAdd = {
                    parents = with(parents, it, ::parentProblem)
                    newParent = ""
                },
                onRemove = { parents = parents - it },
            )
            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.daily_template))
            Note(stringResource(R.string.tag_template_explain, details.name))
            val chosen = template
            Text(
                chosen ?: stringResource(R.string.daily_template_none),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = stringResource(R.string.template_choose), role = Role.Button) { choosingTemplate = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
            if (chosen != null && remember(index, templatesFolder, chosen) { NoteTemplate.find(index, templatesFolder, chosen) } == null) {
                Note(stringResource(R.string.daily_template_missing), error = true)
            }
        }
    }
}

/** Escribe [changes] en la página del tag, o la crea con ellos. */
private suspend fun saveTagPage(context: Context, tree: Uri, folder: String, tag: VaultIndex.TagDetails, changes: List<PageChange>): TagSaved =
    withContext(NonCancellable + Editing.disk) {
        try {
            val page = tag.pageId
            if (page == null) {
                val created = NewFile.create(SafNoteFolder(context.contentResolver, tree).subfolder(folder), tag.name, TagPageEdit.create(changes))
                return@withContext if (created) TagSaved.Done else TagSaved.Changed
            }
            when (val result = Editing.get(context).change(Appending.uri(tree, page), NoteEdit.PageFields(tag.page, changes))) {
                SaveResult.Saved, SaveResult.Same -> TagSaved.Done
                is SaveResult.NotEditable -> TagSaved.Failed(notEditable(context, result.reason))
                SaveResult.Changed, SaveResult.Gone, is SaveResult.Unresolved, is SaveResult.Conflict, is SaveResult.Unfinished -> TagSaved.Changed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            TagSaved.Failed(context.getString(R.string.error_write, e.message))
        } catch (e: RuntimeException) {
            // Lo que relance el proveedor de la carpeta.
            TagSaved.Failed(context.getString(R.string.error_write, e.message ?: e.javaClass.simpleName))
        }
    }

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(color: TagColor?, onPick: (TagColor?) -> Unit) {
    val look = LocalLook.current
    var custom by remember { mutableStateOf(false) }
    FlowRow(Modifier.padding(horizontal = 12.dp).selectableGroup()) {
        for (name in TAG_COLORS) {
            val option = TagColor.Named(name)
            val ink = look.tagColor(option) ?: continue
            // Uno que se escribió de otra forma (`violeta`) también se ve elegido.
            val selected = color is TagColor.Named && look.tagColor(color) == ink
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onPick(option) })
                    .semantics { contentDescription = name },
            ) {
                Box(Modifier.size(32.dp).background(ink, CircleShape), contentAlignment = Alignment.Center) {
                    if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = if (ink.luminance() > 0.4f) Color.Black else Color.White)
                }
            }
        }
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = color == null, onClick = { onPick(null) }, label = { Text(stringResource(R.string.tag_color_none)) })
        val own = color is TagColor.Hex || color is TagColor.Named && look.tagColor(color) == null
        FilterChip(
            selected = own,
            onClick = { custom = true },
            label = { Text(if (own) written(color) else stringResource(R.string.tag_color_other)) },
        )
    }
    if (custom) {
        TextPrompt(
            title = stringResource(R.string.tag_color_other),
            label = stringResource(R.string.tag_color_hex),
            action = stringResource(R.string.tag_use),
            initial = if (color is TagColor.Hex) written(color) else "#",
            capitalization = KeyboardCapitalization.None,
            check = { text ->
                val valid = TagColor.parse("#" + text.trim().removePrefix("#")) is TagColor.Hex
                PromptCheck(valid, if (valid || text.trim().length < 4) null else stringResource(R.string.tag_color_wrong))
            },
            onDone = {
                custom = false
                onPick(TagColor.parse("#" + it.trim().removePrefix("#")))
            },
            onDismiss = { custom = false },
        )
    }
}

private fun written(color: TagColor?): String = when (color) {
    null -> ""
    is TagColor.Named -> color.name
    is TagColor.Hex -> "#%06x".format(color.rgb)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconPicker(icon: TagIcon?, color: Color, onPick: (TagIcon?) -> Unit) {
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf<IconSearch?>(null) }
    var found by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(query) {
        found = withContext(Dispatchers.Default) {
            val all = search ?: iconSearch().also { search = it }
            all.find(query)
        }
    }
    // Pocos de entrada: que se vea que abajo hay más que elegir.
    var all by remember(query) { mutableStateOf(false) }
    val few = if (query.isBlank()) FEW_ICONS else 3 * FEW_ICONS / 2
    // Un emoji pegado o del teclado vale tal cual.
    val emoji = TagIcon.parse(query.trim()) as? TagIcon.Emoji
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.tag_icon_search)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f),
        )
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = icon == null, onClick = { onPick(null) }, label = { Text(stringResource(R.string.tag_icon_none)) })
        if (icon != null) {
            FilterChip(
                selected = true,
                onClick = {},
                leadingIcon = { TagMark(icon, color) },
                label = { Text(if (icon is TagIcon.FromSet) icon.name else stringResource(R.string.tag_icon_emoji)) },
            )
        }
    }
    FlowRow(Modifier.padding(horizontal = 12.dp).selectableGroup()) {
        if (emoji != null) IconOption(emoji, emoji.text, icon == emoji, color, onPick)
        for (name in if (all) found else found.take(few)) {
            val option = TagIcon.FromSet("tabler", name)
            IconOption(option, name, icon == option, color, onPick)
        }
    }
    if (!all && found.size > few) TextButton(onClick = { all = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.tag_icon_more)) }
    if (found.isEmpty() && emoji == null && query.isNotBlank()) Note(stringResource(R.string.tag_icon_nothing))
}

/** Dos filas en un teléfono. */
private const val FEW_ICONS = 16

@Composable
private fun IconOption(option: TagIcon, name: String, selected: Boolean, color: Color, onPick: (TagIcon?) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = { onPick(option) })
            .semantics { contentDescription = name },
    ) { TagMark(option, color) }
}

/**
 * Una lista de tags con su campo para agregar otro. Lo que dice sobre lo
 * escrito va arriba del campo: debajo lo taparía el teclado.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagNames(
    names: List<String>,
    typed: String,
    label: String,
    suggestions: List<String>,
    notes: List<String>,
    error: String?,
    onType: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (name in names) {
            InputChip(
                selected = false,
                onClick = { onRemove(name) },
                label = { Text("#$name") },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.tag_remove, name), modifier = Modifier.size(18.dp)) },
            )
        }
    }
    if (suggestions.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (name in suggestions) SuggestionChip(onClick = { onAdd(name) }, label = { Text("#$name") })
        }
    }
    for (note in notes) Note(note)
    if (error != null) Note(error, error = true)
    val ready = typed.isNotBlank() && error == null
    OutlinedTextField(
        value = typed,
        onValueChange = onType,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        trailingIcon = {
            IconButton(onClick = { onAdd(typed) }, enabled = ready) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.tag_add)) }
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (ready) onAdd(typed) }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}
