package io.github.alexglezfelix.metalmind

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.Backlink
import io.github.alexglezfelix.metalmind.core.Frontmatter
import io.github.alexglezfelix.metalmind.core.Heading
import io.github.alexglezfelix.metalmind.core.IndexedNote
import io.github.alexglezfelix.metalmind.core.NoteDocument
import io.github.alexglezfelix.metalmind.core.NoteMarkdown
import io.github.alexglezfelix.metalmind.core.TagScanner
import io.github.alexglezfelix.metalmind.core.TagSuggestion
import io.github.alexglezfelix.metalmind.core.TaskBox
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Una nota del vault para leer: el markdown renderizado por bloques (ver
 * [NoteMarkdown] y [NoteBlock]), con los `#tag`, los `[[links]]` y las URL
 * tocables. El texto se puede seleccionar para copiarlo. Si se permite modificar
 * notas, desde aquí se edita ([EditorScreen]) o se le agrega algo al final
 * ([AppendBar]); si no, los mismos botones dicen dónde permitirlo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(
    note: IndexedNote?,
    vault: VaultState,
    onBack: () -> Unit,
    onTag: (String) -> Unit,
    onLink: (String) -> Unit,
    onOpen: (String) -> Unit,
    snackbar: SnackbarHostState,
    actions: @Composable RowScope.() -> Unit,
    onSettings: () -> Unit,
    /** Mandar esta nota a la papelera. */
    onTrash: (IndexedNote) -> Unit,
    modifier: Modifier = Modifier,
    /** Qué abrir ya; [onStarted], cuando se abrió. */
    start: NoteStart? = null,
    onStarted: () -> Unit = {},
) {
    val document = note?.let { rememberDocument(it.id, it.text) }
    val look = LocalLook.current
    val colors = look.note
    val formulas = rememberFormulas(document, colors.text.toArgb())
    val links = rememberBacklinks(vault.index, note?.id)
    // El índice cambia más que los colores: con los mismos, la nota no se vuelve a armar.
    val pageColors = remember(vault.index) { vault.index?.tagColors().orEmpty() }
    val tagColors = remember(pageColors, look) {
        buildMap { for ((tag, color) in pageColors) look.tagColor(color)?.let { put(tag, it) } }
    }
    val list = rememberLazyListState()
    val pieces = remember(document) { document?.let { notePieces(it.blocks) }.orEmpty() }
    // Dónde está cada bloque en la lista, que empieza con los tags.
    val places = remember(pieces) { pieceStarts(pieces).map { it + 1 } }
    val scope = rememberCoroutineScope()
    fun goTo(heading: Heading) {
        scope.launch { list.scrollToItem(places[heading.block]) }
    }
    // Con el índice abierto, el encabezado de donde se iba (-1, antes del primero).
    var outline by rememberSaveable { mutableStateOf<Int?>(null) }
    val headings = document?.headings.orEmpty()
    outline?.let { current ->
        if (headings.isNotEmpty()) NoteOutline(headings, current, ::goTo, onClose = { outline = null })
    }
    val context = LocalContext.current
    val uri = rememberEditableUri(note)
    val editor = rememberNoteEditorState(uri)
    val append = rememberAppendState(uri)
    var explaining by rememberSaveable { mutableStateOf(false) }
    val tasks = remember(note?.id) { TaskToggles(document?.source.orEmpty()) }
    remember(tasks, document) { document?.source?.also(tasks::read) }
    if (explaining) {
        EditingOffDialog(
            onSettings = {
                explaining = false
                onSettings()
            },
            onDismiss = { explaining = false },
        )
    }
    fun edit(cursor: (String) -> Int) {
        if (uri == null) {
            explaining = true
            return
        }
        scope.launch {
            editor.open(context, uri, cursor)?.let { snackbar.showSnackbar(it, duration = SnackbarDuration.Long) }
        }
    }
    // Al dejar el editor, el renglón donde se estaba. El índice tarda un poco en
    // traer lo guardado, y entonces puede ser otro bloque.
    var returnTo by remember(note?.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(returnTo, document) {
        val line = returnTo ?: return@LaunchedEffect
        if (document != null) list.showLine(line, document, places, pieces.size)
    }
    LaunchedEffect(returnTo) {
        if (returnTo == null) return@LaunchedEffect
        delay(RETURN_MS)
        returnTo = null
    }
    fun startAppending(state: AppendState) {
        // Con dos paneles la nota ya podía estar abierta, y su borrador acaba de cambiar.
        state.keep()
        state.refresh()
        state.open = true
        state.asked = true
        scope.launch { list.showEnd(pieces.size) }
    }
    LaunchedEffect(append, start, document) {
        if (start == null || document == null) return@LaunchedEffect
        when (start) {
            NoteStart.Edit -> edit { it.length }
            NoteStart.Append -> if (append != null) startAppending(append) else explaining = true
        }
        onStarted()
    }
    // Lo que decía la nota al guardar: cuando diga otra cosa, a ver lo agregado.
    var before by remember(note?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(pieces) {
        if (before == null || before == note?.text || pieces.isEmpty()) return@LaunchedEffect
        before = null
        list.showEnd(pieces.size)
    }
    editor.session?.let { session ->
        key(session) {
            EditorScreen(
                session = session,
                title = note?.title.orEmpty(),
                index = vault.index ?: VaultIndex.EMPTY,
                snackbar = snackbar,
                onSaved = vault::refresh,
                onClose = {
                    returnTo = session.field.cursorLine
                    editor.close()
                },
                modifier = modifier,
            )
        }
        return
    }
    val headingMissing = stringResource(R.string.heading_missing)
    // `[[#Título]]` no sale de la nota; los demás links, sí.
    val followLink: (String) -> Unit = { target ->
        if (target.startsWith("#")) {
            val heading = document?.heading(target)
            if (heading != null) goTo(heading) else scope.launch { snackbar.showSnackbar(headingMissing.format(target.drop(1))) }
        } else {
            onLink(target)
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = { Text(note?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    if (headings.size > 1) {
                        IconButton(onClick = { outline = headings.indexOfLast { places[it.block] <= list.firstVisibleItemIndex } }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.outline))
                        }
                    }
                    actions()
                    if (note != null) {
                        Box {
                            var menu by remember(note.id) { mutableStateOf(false) }
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.editor_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                TrashMenuItem {
                                    menu = false
                                    // Lo último que se escribió para agregarle, que también cuente.
                                    append?.keep()
                                    onTrash(note)
                                }
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (note != null && document != null && append?.open != true) {
                EditButtons(
                    onEdit = {
                        val line = list.firstLine(document, places, pieces.size)
                        edit { text -> lineStart(text, line) }
                    },
                    onAppend = { if (append != null) startAppending(append) else explaining = true },
                )
            }
        },
        bottomBar = {
            if (append != null && append.open && note != null) {
                AppendBar(
                    append,
                    note.text,
                    vault.index ?: VaultIndex.EMPTY,
                    onDone = { message, saved ->
                        if (saved) before = note.text
                        vault.refresh()
                        scope.launch { snackbar.showSnackbar(message, duration = if (saved) SnackbarDuration.Short else SnackbarDuration.Long) }
                    },
                )
            }
        },
    ) { padding ->
        if (note == null) {
            Text(
                stringResource(R.string.note_gone),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(padding).padding(16.dp),
            )
            return@Scaffold
        }
        // Sin la nota armada no hay lista: vacía, olvidaría por dónde iba.
        if (document == null || formulas == null) return@Scaffold
        if (editor.opening) LinearProgressIndicator(Modifier.padding(padding).fillMaxWidth())
        BoxWithConstraints(Modifier.padding(padding)) {
            val width = constraints.maxWidth - with(LocalDensity.current) { (LocalReading.current.padding * 2).roundToPx() }
            val text = rememberNoteText(look, tagColors, width, formulas, onTag, followLink, snackbar, tasks) { box ->
                if (uri == null) {
                    explaining = true
                } else {
                    tasks.toggle(context, uri, box) { problem ->
                        vault.refresh()
                        if (problem != null) scope.launch { snackbar.showSnackbar(problem, duration = SnackbarDuration.Long) }
                    }
                }
            }
            NoteBody(
                pieces = pieces,
                tags = remember(note.text, vault.index) { frontmatterTags(note.text).map { vault.index?.tag(it) ?: TagSuggestion(it, 0) } },
                list = list,
                text = text,
                images = remember(vault.images, note.path) { NoteImages(vault.images, note.path) },
                links = links,
                // Que los botones no tapen el final.
                bottom = if (append?.open != true) 144.dp else 8.dp,
                onTag = onTag,
                onOpen = onOpen,
            )
        }
    }
}

/** El renglón de la nota que está arriba en la pantalla. [places] es dónde empieza cada bloque en la lista. */
private fun LazyListState.firstLine(document: NoteDocument, places: List<Int>, pieces: Int): Int {
    val item = firstVisibleItemIndex
    val block = places.indexOfLast { it <= item }
    if (block < 0) return document.line(0, 0f)
    val size = layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }?.size ?: 0
    val inside = if (size > 0) firstVisibleItemScrollOffset.toFloat() / size else 0f
    val end = places.getOrElse(block + 1) { pieces + 1 }
    return document.line(block, (item - places[block] + inside) / (end - places[block]))
}

/** Deja arriba el renglón [line], o tan arriba como dé la nota. */
private suspend fun LazyListState.showLine(line: Int, document: NoteDocument, places: List<Int>, pieces: Int) {
    if (places.isEmpty()) return
    val (block, fraction) = document.place(line)
    val end = places.getOrElse(block + 1) { pieces + 1 }
    val at = places[block] + fraction * (end - places[block])
    val item = at.toInt().coerceAtMost(end - 1)
    scrollToItem(item)
    val size = layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }?.size ?: return
    scrollToItem(item, ((at - item) * size).toInt())
}

/** Dónde empieza el renglón [line]; si está vacío, el siguiente que no. */
private fun lineStart(text: String, line: Int): Int {
    var at = 0
    repeat(line) { at = text.indexOf('\n', at).let { if (it < 0) return text.length else it + 1 } }
    var next = at
    while (next < text.length && text[next].isWhitespace()) next++
    return if (next == text.length) at else maxOf(at, text.lastIndexOf('\n', next) + 1)
}

private const val RETURN_MS = 3_000L

/** Lo que se puede pedir al abrir una nota: editarla desde el final, o agregarle algo. */
enum class NoteStart { Edit, Append }

/**
 * La nota [id] en bloques. Una corta, enseguida; una larga, en otro hilo: mientras
 * tanto, `null` o, si solo cambió el texto, como estaba.
 */
@Composable
private fun rememberDocument(id: String, text: String): NoteDocument? {
    val short = if (text.length <= IMMEDIATE_CHARS) remember(text) { NoteMarkdown.parse(text) } else null
    var long by remember(id) { mutableStateOf<NoteDocument?>(null) }
    LaunchedEffect(id, text) {
        long = if (text.length <= IMMEDIATE_CHARS) null else withContext(Dispatchers.Default) { NoteMarkdown.parse(text) }
    }
    return short ?: long
}

@Composable
private fun rememberNoteText(
    look: Look,
    tagColors: Map<String, Color>,
    width: Int,
    formulas: Formulas,
    onTag: (String) -> Unit,
    onLink: (String) -> Unit,
    snackbar: SnackbarHostState,
    tasks: TaskToggles,
    onTask: (TaskBox) -> Unit,
): NoteTextStyle {
    // El texto se arma una vez por nota; los toques llaman siempre a lo último.
    val tag by rememberUpdatedState(onTag)
    val link by rememberUpdatedState(onLink)
    val task by rememberUpdatedState(onTask)
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val noApp = stringResource(R.string.url_no_app)
    val url by rememberUpdatedState<(String) -> Unit> { target ->
        // Sin una app que abra el link (ni navegador), un aviso en vez de cerrar la app.
        if (runCatching { uriHandler.openUri(target) }.isFailure) {
            scope.launch { snackbar.showSnackbar(noApp.format(target)) }
        }
    }
    val clipboard = LocalClipboardManager.current
    val copied = stringResource(R.string.copied)
    val copy by rememberUpdatedState<(String) -> Unit> { code ->
        clipboard.setText(AnnotatedString(code))
        // Desde Android 13 el sistema ya enseña lo copiado.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(copied) }
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(look, tagColors, width, formulas, measurer, density, tasks) {
        val actions = NoteActions({ tag(it) }, { link(it) }, { url(it) }, { copy(it) }, { task(it) }, tasks::isChecked)
        NoteTextStyle(look.note, actions, width, formulas, look.mathScale, measurer, density, tagColors)
    }
}

@Composable
private fun NoteBody(
    pieces: List<NotePiece>,
    tags: List<TagSuggestion>,
    list: LazyListState,
    text: NoteTextStyle,
    images: NoteImages,
    links: List<Backlink>?,
    bottom: Dp,
    onTag: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val noteClipboard = remember(clipboard) { NoteClipboard(clipboard) }
    CompositionLocalProvider(LocalClipboardManager provides noteClipboard) {
        SelectionContainer(Modifier.fillMaxSize()) {
            LazyColumn(state = list, contentPadding = LocalReading.current.padding.let { PaddingValues(it, 8.dp, it, bottom) }, modifier = Modifier.fillMaxSize()) {
                // Siempre está, aunque no haya tags: los bloques empiezan en el elemento 1.
                item(contentType = "tags") { DisableSelection { NoteTags(tags, onTag) } }
                items(pieces.size, contentType = { pieces[it].block::class }) { NoteBlock(pieces, it, text, images) }
                backlinks(links, onOpen)
            }
        }
    }
}

@Composable
private fun NoteTags(tags: List<TagSuggestion>, onTag: (String) -> Unit) {
    if (tags.isEmpty()) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val look = LocalLook.current
        for (tag in tags) {
            val color = look.tagColor(tag.color) ?: look.tagMark
            SuggestionChip(
                onClick = { onTag(tag.name) },
                icon = tag.icon?.let { { TagMark(it, color) } },
                label = { Text("#${tag.name}", color = color) },
            )
        }
    }
}

/** Los tags de `tags:` en el frontmatter, sin repetir. */
private fun frontmatterTags(text: String): List<String> {
    val split = Frontmatter.split(text) ?: return emptyList()
    return TagScanner.tags(text.substring(0, split.body)).distinct()
}

/** Lo que se arma sin que se note en el hilo principal: unas pocas páginas. */
private const val IMMEDIATE_CHARS = 8_000
