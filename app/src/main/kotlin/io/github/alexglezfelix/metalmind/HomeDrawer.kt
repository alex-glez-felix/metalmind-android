package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.DrawerSection
import io.github.alexglezfelix.metalmind.core.Folder
import io.github.alexglezfelix.metalmind.core.FolderRow
import io.github.alexglezfelix.metalmind.core.FolderTree
import io.github.alexglezfelix.metalmind.core.NoteSource
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.Place
import io.github.alexglezfelix.metalmind.core.TemplateItem
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lo que cuenta el panel, sacado del índice de una vez. */
private class DrawerCounts(val index: VaultIndex, val folders: Folder, val templates: List<TemplateItem>, val inbox: Int)

/** Sangría por nivel de carpeta. */
private val INDENT = 16.dp

/** Hasta dónde se sangra un tag: más adentro, el nombre no cabría. */
private const val MAX_INDENT = 6

/** El panel lateral: a dónde se puede ir en el vault. */
@Composable
fun HomeDrawer(
    folderName: String,
    index: VaultIndex?,
    current: Place,
    onHome: () -> Unit,
    onSource: (NoteSource) -> Unit,
    onNewTag: () -> Unit,
    onCustomizeTag: (String) -> Unit,
    templatesFolder: String,
    onTemplate: (String) -> Unit,
    onNewTemplate: () -> Unit,
    onSettings: () -> Unit,
) {
    var counts by remember { mutableStateOf<DrawerCounts?>(null) }
    LaunchedEffect(index, templatesFolder) {
        if (index == null) return@LaunchedEffect
        counts = withContext(Dispatchers.Default) {
            // Contar los tags es lo que cuesta; después, abrir y cerrar es enseguida.
            index.tags()
            DrawerCounts(index, index.folders(), NoteTemplate.list(index, templatesFolder), index.inboxCount)
        }
    }
    var open by rememberSaveable { mutableStateOf(listOf<String>()) }
    var openTags by rememberSaveable { mutableStateOf(listOf<String>()) }
    val context = LocalContext.current
    val settings = remember { VaultSettings(context.applicationContext) }
    var closed by remember { mutableStateOf(settings.closedSections) }

    @Composable
    fun Section(section: DrawerSection, title: Int, add: DrawerAdd? = null) = SectionHeader(stringResource(title), open = section !in closed, add) {
        closed = if (section in closed) closed - section else closed + section
        settings.closedSections = closed
    }

    val source = (current as? Place.Notes)?.source
    val shown = counts
    val folders = remember(shown, open) { shown?.let { FolderTree.rows(it.folders, open.toSet()) }.orEmpty() }

    val tags = remember(shown, openTags) { shown?.index?.tagRows(openTags.toSet()).orEmpty() }
    val look = LocalLook.current

    ModalDrawerSheet {
        Text(
            folderName,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                DrawerItem(stringResource(R.string.home), null, selected = current == Place.Home, onClick = onHome) {
                    Icon(Icons.Filled.Home, contentDescription = null)
                }
            }
            item {
                DrawerItem(
                    stringResource(R.string.inbox),
                    shown?.inbox,
                    selected = source == NoteSource.Inbox,
                    onClick = { onSource(NoteSource.Inbox) },
                ) { Icon(painterResource(R.drawable.ic_inbox), contentDescription = null) }
            }
            item {
                val all = NoteSource.InFolder("")
                DrawerItem(
                    stringResource(R.string.all_notes),
                    shown?.folders?.notes,
                    selected = source == all,
                    onClick = { onSource(all) },
                ) { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) }
            }
            if (folders.isNotEmpty()) item { Section(DrawerSection.Folders, R.string.folders) }
            items(if (DrawerSection.Folders in closed) emptyList() else folders, key = { "carpeta:${it.folder.path}" }) { row ->
                val target = NoteSource.InFolder(row.folder.path)
                FolderItem(
                    row,
                    selected = source == target,
                    onClick = { onSource(target) },
                    onToggle = { open = if (row.open == true) open - row.folder.path else open + row.folder.path },
                )
            }
            // Aunque no haya ninguno: aquí se crean.
            if (shown != null) item { Section(DrawerSection.Tags, R.string.tags, DrawerAdd(R.string.tag_new, onNewTag)) }
            items(if (DrawerSection.Tags in closed) emptyList() else tags, key = { "tag:${it.path}" }) { row ->
                val target = NoteSource.Tagged(row.tag.name)
                val color = look.tagColor(row.tag.color)
                DrawerItem(
                    row.tag.name,
                    row.tag.notes,
                    selected = source == target,
                    onClick = { onSource(target) },
                    modifier = Modifier.padding(start = INDENT * minOf(row.depth, MAX_INDENT)),
                    color = color ?: Color.Unspecified,
                    onLongClick = { onCustomizeTag(row.tag.name) },
                    trailing = row.open?.let { isOpen ->
                        {
                            FoldButton(row.tag.name, isOpen) { openTags = if (isOpen) openTags - row.path else openTags + row.path }
                        }
                    },
                ) { TagMark(row.tag.icon, color ?: look.tagMark) }
            }
            if (shown != null) {
                item { Section(DrawerSection.Templates, R.string.templates, DrawerAdd(R.string.template_new, onNewTemplate)) }
            }
            val templates = shown?.templates.orEmpty()
            items(if (DrawerSection.Templates in closed) emptyList() else templates, key = { "plantilla:${it.name}" }) { template ->
                DrawerItem(template.name, null, selected = false, onClick = { onTemplate(template.name) }) {
                    Icon(painterResource(R.drawable.ic_template), contentDescription = null)
                }
            }
        }
        HorizontalDivider()
        DrawerItem(stringResource(R.string.settings), null, selected = false, onClick = onSettings) {
            Icon(Icons.Filled.Settings, contentDescription = null)
        }
    }
}

/** El + del encabezado de una sección, con lo que crea ([label]). */
private class DrawerAdd(val label: Int, val onClick: () -> Unit)

/**
 * El encabezado de una sección, que la pliega entera, y si se le pueden
 * agregar cosas, su +. Cada uno ocupa 48 dp. TalkBack dice si está plegada y
 * qué hace tocarlo, y se detiene aparte en el +.
 */
@Composable
private fun SectionHeader(title: String, open: Boolean, add: DrawerAdd?, onToggle: () -> Unit) {
    val state = stringResource(if (open) R.string.section_open else R.string.section_closed)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = 8.dp, end = 8.dp, top = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                onClickLabel = stringResource(if (open) R.string.close_folder else R.string.open_folder, title),
                role = Role.Button,
                onClick = onToggle,
            )
            .semantics {
                heading()
                stateDescription = state
            }
            .padding(start = 8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (add != null) {
            IconButton(onClick = add.onClick) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = stringResource(add.label),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(
                if (open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FolderItem(row: FolderRow, selected: Boolean, onClick: () -> Unit, onToggle: () -> Unit) {
    DrawerItem(
        row.folder.name,
        row.folder.notes,
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(start = INDENT * row.depth),
    ) {
        FoldButton(row.folder.name, open = row.open ?: return@DrawerItem, onToggle)
    }
}

/** La flecha que despliega lo que cuelga de una fila. */
@Composable
private fun FoldButton(name: String, open: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            if (open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(if (open) R.string.close_folder else R.string.open_folder, name),
        )
    }
}

/**
 * Una fila del panel: lo que va en [leading] ocupa siempre lo mismo, para que
 * los nombres queden alineados. Con [trailing], un botón al final.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerItem(
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    leading: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(horizontal = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = if (onLongClick != null) stringResource(R.string.tag_customize) else null,
                onLongClick = onLongClick?.let {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        it()
                    }
                },
            )
            .padding(end = if (trailing == null) 16.dp else 0.dp),
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { leading() }
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                count.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        trailing?.invoke()
    }
}
