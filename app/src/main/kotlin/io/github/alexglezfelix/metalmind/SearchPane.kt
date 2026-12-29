package io.github.alexglezfelix.metalmind

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.PinnedNotes
import io.github.alexglezfelix.metalmind.core.SearchHit
import io.github.alexglezfelix.metalmind.core.TagCompletion
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * La búsqueda: el índice del vault, lo escrito, los resultados y las notas
 * abiertas. La comparten la pantalla de búsqueda y, con dos paneles, la
 * captura.
 */
@Stable
class SearchState(
    fieldState: MutableState<TextFieldValue>,
    selectedState: MutableState<String?>,
    openedState: MutableState<List<String>>,
    internal val vault: VaultState = VaultState(),
) {
    /** `null` mientras se lee la caché; después, al día con el vault. */
    val index: VaultIndex? get() = vault.index
    val reading: Boolean get() = vault.reading
    val readFailed: Boolean get() = vault.readFailed

    var field by fieldState
        private set
    var hits by mutableStateOf(emptyList<SearchHit>())
        private set

    /** El resultado marcado: con las flechas o, con dos paneles, el que se ve a la derecha. */
    var selected by selectedState
        private set

    /** Las notas abiertas, de la primera a la que se ve: atrás vuelve a la anterior. */
    var opened by openedState
        private set
    val openNote: String? get() = opened.lastOrNull()

    /** Una nota que hay que abrir ya para escribir en ella, y dónde. */
    var start by mutableStateOf<Pair<String, NoteStart>?>(null)

    val fieldFocus = FocusRequester()

    /** Si el foco está en el campo de búsqueda (ahí las flechas recorren la lista). */
    var fieldFocused by mutableStateOf(false)
        internal set
    val snackbar = SnackbarHostState()

    /** Releer el vault: solo las notas que cambiaron. */
    fun refresh() = vault.refresh()

    internal fun updateHits(hits: List<SearchHit>) {
        this.hits = hits
    }

    fun edit(value: TextFieldValue) {
        // Otra búsqueda: Enter vuelve a abrir el primero.
        if (value.text != field.text) selected = null
        field = value
    }

    /**
     * Abre una nota desde la lista: reemplaza las que hubiera abiertas. Con
     * [mark] queda marcada (con dos paneles, es la que se ve a la derecha);
     * en un panel no, para que Enter siga abriendo el primero.
     */
    fun show(id: String, mark: Boolean) {
        if (mark) selected = id
        opened = listOf(id)
    }

    /** Sigue un `[[link]]`. `false` si no hay ninguna nota así. */
    fun follow(target: String): Boolean {
        val from = openNote?.let { index?.note(it)?.path }.orEmpty()
        val note = index?.resolve(target, from) ?: return false
        opened = opened + note.id
        return true
    }

    /** Abre una nota encima de la que se ve, como un `[[link]]`. */
    fun open(id: String) {
        opened = opened + id
    }

    /** Vuelve a la nota anterior. `false` si no había ninguna abierta. */
    fun back(): Boolean {
        if (opened.isEmpty()) return false
        opened = opened.dropLast(1)
        return true
    }

    /** La nota [id] ya no está: atrás tampoco vuelve a ella. */
    fun forget(id: String) {
        opened = opened.filterNot { it == id }
        hits = hits.filterNot { it.id == id }
        if (selected == id) selected = null
    }

    fun closeNotes() {
        opened = emptyList()
    }

    fun searchTag(name: String) {
        val text = "#$name "
        edit(TextFieldValue(text, TextRange(text.length)))
        opened = emptyList()
    }

    /** Mueve la marca con las flechas; con dos paneles, la nota se ve a la derecha. */
    fun move(delta: Int, showRight: Boolean) {
        val next = Panes.step(hits.map { it.id }, selected, delta) ?: return
        if (showRight) show(next, mark = true) else selected = next
    }

    /** Lo que abre Enter: el marcado si sigue en la lista, si no el primero. */
    fun submitTarget(): String? = hits.firstOrNull { it.id == selected }?.id ?: hits.firstOrNull()?.id
}

@Composable
fun rememberSearchState(tree: Uri): SearchState {
    // Con la carpeta: al cambiarla, lo buscado y las notas abiertas eran del
    // vault anterior (la nota abierta saldría como que ya no está).
    val field = rememberSaveable(tree, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val selected = rememberSaveable(tree) { mutableStateOf<String?>(null) }
    val opened = rememberSaveable(tree) { mutableStateOf(listOf<String>()) }
    val vault = rememberVaultState(tree)
    return remember(tree) { SearchState(field, selected, opened, vault) }
}

/**
 * El campo de búsqueda y los resultados. Con [twoPanes], las flechas muestran
 * a la derecha el resultado marcado.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchPane(
    state: SearchState,
    twoPanes: Boolean,
    navigationIcon: @Composable () -> Unit,
    autoFocus: Boolean,
    onTrash: (SearchHit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val current = state.index
    // En otro hilo: con miles de notas, cada tecla no frena el teclado.
    val text = state.field.text
    LaunchedEffect(text, current) {
        if (current != null) state.updateHits(withContext(Dispatchers.Default) { current.search(text) })
    }
    val field = state.field
    val tagQuery = if (field.selection.collapsed) TagCompletion.at(field.text, field.selection.end) else null
    val suggestions = remember(tagQuery, current) { tagQuery?.let { current?.suggestions(it.prefix) }.orEmpty() }

    fun open(id: String) {
        keyboard?.hide()
        state.show(id, mark = twoPanes)
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = navigationIcon,
                title = {
                    SearchField(
                        value = field,
                        onValueChange = state::edit,
                        onSubmit = { state.submitTarget()?.let(::open) },
                        onMove = { state.move(it, showRight = twoPanes) },
                        focus = state.fieldFocus,
                        onFocusChange = { state.fieldFocused = it },
                        autoFocus = autoFocus,
                    )
                },
            )
        },
        // Con una nota abierta, el aviso sale en ella.
        snackbarHost = { if (state.openNote == null) SnackbarHost(state.snackbar) },
        bottomBar = {
            if (tagQuery != null && suggestions.isNotEmpty()) {
                TagSuggestions(suggestions) { picked ->
                    val done = TagCompletion.accept(field.text, tagQuery, picked.name)
                    state.edit(TextFieldValue(done.text, TextRange(done.cursor)))
                }
            }
        },
    ) { padding ->
        val notes = current?.noteCount ?: 0
        val status = when {
            notes == 0 && state.reading -> stringResource(R.string.search_reading)
            notes == 0 && state.readFailed -> stringResource(R.string.search_read_failed)
            notes == 0 -> stringResource(R.string.search_no_notes)
            state.hits.isEmpty() -> stringResource(R.string.search_no_results)
            else -> null
        }
        // Con algo marcado, que se vea; si no, los resultados desde arriba (si
        // no, al cambiar, la lista sigue al que estaba primero y queda a media
        // altura). Un solo efecto: si el índice se actualiza con un resultado
        // marcado, la lista no salta al tope.
        val list = rememberLazyListState()
        val hits = state.hits
        val marked = hits.indexOfFirst { it.id == state.selected }
        LaunchedEffect(hits, marked) {
            if (marked < 0) {
                list.scrollToItem(0)
                return@LaunchedEffect
            }
            val info = list.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == marked }
            when {
                item == null -> list.animateScrollToItem(marked)
                item.offset < 0 -> list.animateScrollBy(item.offset.toFloat())
                item.offset + item.size > info.viewportEndOffset ->
                    list.animateScrollBy((item.offset + item.size - info.viewportEndOffset).toFloat())
            }
        }
        LazyColumn(state = list, modifier = Modifier.padding(padding).fillMaxSize()) {
            if (status != null) {
                item {
                    Text(
                        status,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(state.hits, key = { it.id }) { hit ->
                SearchResult(hit, marked = hit.id == state.selected, onClick = { open(hit.id) }, onTrash = { onTrash(hit) })
                HorizontalDivider()
            }
        }
    }
}

/** La nota abierta, con sus `#tag` y `[[links]]` llevando a la búsqueda. */
@Composable
fun OpenNote(state: SearchState, tree: Uri, pins: PinnedNotes, trash: TrashState, modifier: Modifier = Modifier) {
    val id = state.openNote ?: return
    val note = state.index?.note(id)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val missingFormat = stringResource(R.string.link_missing)
    EditorNotices(tree, state.snackbar, onChanged = state::refresh, onOpen = { if (it != state.openNote) state.open(it) })
    // Otra nota, desde arriba; al volver con Atrás, cada una donde iba.
    val scrolls = rememberSaveableStateHolder()
    val depth = state.opened.size
    val key = "$depth\n$id"
    scrolls.SaveableStateProvider(key) {
        DisposableEffect(key) {
            onDispose {
                // Solo se guarda si se abrió otra encima.
                if (state.opened.size <= depth || state.opened[depth - 1] != id) scrolls.removeState(key)
            }
        }
        NoteScreen(
            note = note,
            vault = state.vault,
            onBack = { state.back() },
            onTag = state::searchTag,
            onLink = { target ->
                if (!state.follow(target)) scope.launch { state.snackbar.showSnackbar(missingFormat.format(target)) }
            },
            onOpen = state::open,
            snackbar = state.snackbar,
            actions = { if (note != null) PinButton(pins, note.path) },
            onSettings = { context.startActivity(Intent(context, SettingsActivity::class.java)) },
            onTrash = { trash.ask(it.id, it.path) },
            modifier = modifier,
            start = state.start?.takeIf { it.first == id }?.second,
            onStarted = { state.start = null },
        )
    }
}

/** La papelera en una pantalla con la búsqueda: para sus resultados y la nota abierta. */
@Composable
fun rememberSearchTrash(state: SearchState, tree: Uri): TrashState {
    val context = LocalContext.current
    val trash = rememberTrashState(tree)
    TrashDialogs(
        trash,
        tree,
        state.vault,
        state.snackbar,
        onSent = state::forget,
        onOpen = { id, start ->
            state.start = id to start
            if (id != state.openNote) state.show(id, mark = false)
        },
        onSettings = { context.startActivity(Intent(context, SettingsActivity::class.java)) },
    )
    return trash
}

/** El panel derecho de la búsqueda cuando todavía no se abrió ninguna nota. */
@Composable
fun NoNoteOpen(modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(24.dp)) {
            Text(
                stringResource(R.string.pick_a_note),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SearchField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit,
    onMove: (Int) -> Unit,
    focus: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    autoFocus: Boolean,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (autoFocus) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(stringResource(R.string.search_placeholder)) },
        singleLine = true,
        // La tecla de acción (o Enter) abre el marcado, o el primero.
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        trailingIcon = {
            if (value.text.isNotEmpty()) {
                IconButton(onClick = { onValueChange(TextFieldValue()) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear))
                }
            }
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged { onFocusChange(it.isFocused) }
            .onPreviewKeyEvent {
                // Con teclado físico, las flechas recorren los resultados.
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionDown -> onMove(1)
                    Key.DirectionUp -> onMove(-1)
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResult(hit: SearchHit, marked: Boolean, onClick: () -> Unit, onTrash: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val highlight = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    val folder = hit.path.substringBeforeLast('/', "")
    Box {
        ListItem(
            overlineContent = if (folder.isNotEmpty()) ({ Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
            headlineContent = { Text(highlighted(hit.title, hit.titleHighlights, highlight), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = if (hit.snippet.isNotEmpty()) {
                { Text(highlighted(hit.snippet, hit.highlights, highlight), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            } else {
                null
            },
            colors = if (marked) {
                ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            } else {
                ListItemDefaults.colors()
            },
            modifier = Modifier.combinedClickable(
                onClick = onClick,
                onLongClickLabel = stringResource(R.string.note_options),
                onLongClick = { menu = true },
            ),
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            TrashMenuItem {
                menu = false
                onTrash()
            }
        }
    }
}

private fun highlighted(text: String, ranges: List<IntRange>, style: SpanStyle): AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (range in ranges) {
            if (range.first >= 0 && range.last < text.length) addStyle(style, range.first, range.last + 1)
        }
    }
