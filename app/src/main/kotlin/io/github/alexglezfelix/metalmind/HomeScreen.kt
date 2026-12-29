package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.alexglezfelix.metalmind.core.DailyNote
import io.github.alexglezfelix.metalmind.core.HomeNotes
import io.github.alexglezfelix.metalmind.core.HomeStack
import io.github.alexglezfelix.metalmind.core.IndexedNote
import io.github.alexglezfelix.metalmind.core.NewFile
import io.github.alexglezfelix.metalmind.core.NoteRow
import io.github.alexglezfelix.metalmind.core.NoteSource
import io.github.alexglezfelix.metalmind.core.PinnedNotes
import io.github.alexglezfelix.metalmind.core.Place
import io.github.alexglezfelix.metalmind.core.StartScreen
import io.github.alexglezfelix.metalmind.core.VaultIndex
import io.github.alexglezfelix.metalmind.core.Writing
import java.time.ZonedDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val stackSaver = listSaver<HomeStack, String>(save = { it.encode() }, restore = { HomeStack.decode(it) })

/** Los fragmentos que se calculan antes de mostrar una lista: los que caben en la pantalla. */
private const val VISIBLE_ROWS = 20

/**
 * Inicio (recientes y fijadas), las listas del panel lateral, la nota que se
 * abre desde ellas y los ajustes. A la captura y a la búsqueda se va por
 * [onCapture] y [onSearch], que las abren encima.
 */
@Composable
fun HomeScreen(
    settings: VaultSettings,
    homeRequests: Int,
    onCapture: (template: String?, tag: String?) -> Unit,
    onDaily: (path: String, template: String?) -> Unit,
    onNewTemplate: (name: String) -> Unit,
    onSearch: () -> Unit,
    onStartWithCapture: () -> Unit,
) {
    var folder by remember { mutableStateOf(settings.folder) }
    // La captura también puede elegirla, o descubrir que ya no hay acceso.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { folder = settings.folder }
    val pickFolder = rememberFolderPicker(settings) { folder = it }

    val tree = folder
    if (tree == null) {
        ChooseFolder(lost = settings.folderLost, onChoose = { pickFolder(null) })
        return
    }

    val navigation = rememberSaveable(tree, stateSaver = stackSaver) { mutableStateOf(HomeStack()) }
    var stack by navigation
    LaunchedEffect(homeRequests) { if (homeRequests > 0) stack = HomeStack() }
    val away = rememberAway { stale ->
        if (stale && stack.current == Place.Home && settings.start == StartScreen.Capture) onStartWithCapture()
    }

    key(tree) {
        VaultBrowser(
            tree = tree,
            navigation = navigation,
            templatesFolder = { settings.templatesFolder },
            editNotes = { settings.editNotes },
            daily = { settings.daily },
            onCapture = { template, tag -> away.goInside(); onCapture(template, tag) },
            onDaily = { path, template -> away.goInside(); onDaily(path, template) },
            onNewTemplate = { away.goInside(); onNewTemplate(it) },
            onSearch = { away.goInside(); onSearch() },
            settingsScreen = { back -> SettingsScreen(settings, tree, onChangeFolder = { pickFolder(tree) }, onBack = back) },
        )
    }
}

@Composable
private fun VaultBrowser(
    tree: Uri,
    navigation: MutableState<HomeStack>,
    templatesFolder: () -> String,
    editNotes: () -> Boolean,
    daily: () -> DailyNote,
    onCapture: (template: String?, tag: String?) -> Unit,
    onDaily: (path: String, template: String?) -> Unit,
    onNewTemplate: (name: String) -> Unit,
    onSearch: () -> Unit,
    settingsScreen: @Composable (onBack: () -> Unit) -> Unit,
) {
    // El estado y no su valor: Compose da por iguales dos `::back` aunque
    // hayan capturado otra pila, y Atrás se quedaría con la primera.
    var stack by navigation
    val vault = rememberVaultState(tree)
    val pins = rememberPins(tree)
    val pinned by pins.paths.collectAsState()
    val lists = rememberNoteLists(tree, vault.index, pinned, stack.list)
    val snackbar = remember { SnackbarHostState() }
    ThemeNotice(snackbar)
    val scope = rememberCoroutineScope()
    LeaveNotices(snackbar)
    RescueRecordings(tree)
    // Una nota que hay que abrir ya para escribir en ella.
    var startIn by rememberSaveable { mutableStateOf<String?>(null) }
    var start by rememberSaveable { mutableStateOf<NoteStart?>(null) }
    fun startNote(id: String, with: NoteStart) {
        startIn = id
        start = with
        if ((stack.current as? Place.Note)?.id != id) stack = stack.show(id)
    }
    val trash = rememberTrashState(tree)
    TrashDialogs(
        trash,
        tree,
        vault,
        snackbar,
        onSent = { stack = stack.without(it) },
        onOpen = ::startNote,
        onSettings = { stack = stack.open(Place.Settings) },
    )

    // Cada lista y cada nota recuerda por dónde iba mientras se pueda volver a ella.
    val scrolls = rememberSaveableStateHolder()
    fun scrollKey(at: HomeStack) = at.encode().joinToString("\n")
    fun back() {
        val before = stack.back() ?: return
        scrolls.removeState(scrollKey(stack))
        stack = before
    }
    BackHandler(enabled = stack.places.isNotEmpty(), onBack = ::back)

    val drawer = rememberDrawerState(DrawerValue.Closed)
    if (stack.current == Place.Settings) {
        // El panel desaparece con la lista: que al volver no siga abierto.
        LaunchedEffect(Unit) { drawer.snapTo(DrawerValue.Closed) }
        settingsScreen(::back)
        return
    }
    // El tag que se está personalizando, y si se está creando.
    var customizing by rememberSaveable { mutableStateOf<String?>(null) }
    var creatingTag by rememberSaveable { mutableStateOf(false) }
    val customized = customizing
    val loaded = vault.index
    if (customized != null && loaded != null) {
        LaunchedEffect(Unit) { drawer.snapTo(DrawerValue.Closed) }
        TagScreen(
            tag = customized,
            creating = creatingTag,
            vault = vault,
            index = loaded,
            tree = tree,
            templatesFolder = templatesFolder(),
            onOpenPage = { id ->
                customizing = null
                stack = stack.open(Place.Note(id))
            },
            onClose = { message ->
                customizing = null
                if (message != null) {
                    // A verlo, como al crear uno sin más.
                    if (creatingTag) stack = HomeStack().goTo(NoteSource.Tagged(customized))
                    scope.launch { snackbar.showSnackbar(message) }
                }
                creatingTag = false
            },
        )
        return
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    // Una página que ya existe es una nota más: cambiarla pide el mismo permiso.
    var explaining by rememberSaveable { mutableStateOf(false) }
    if (explaining) {
        EditingOffDialog(
            onSettings = {
                explaining = false
                stack = stack.open(Place.Settings)
            },
            onDismiss = { explaining = false },
        )
    }
    fun customize(tag: String) {
        val index = vault.index ?: return
        if (index.tagDetails(tag).pageId != null && !editNotes()) explaining = true else customizing = tag
    }
    if (editNotes()) OrphanDrafts(tree, vault, snackbar)
    InterruptedAppends(tree, editNotes(), onChanged = vault::refresh, onOpen = { stack = stack.open(Place.Note(it)) })
    EditorNotices(tree, snackbar, onChanged = vault::refresh, onOpen = { if ((stack.current as? Place.Note)?.id != it) stack = stack.show(it) })
    fun fromDrawer(to: HomeStack) {
        scrolls.removeState(scrollKey(to))
        stack = to
        scope.launch { drawer.close() }
    }

    var choosingTemplate by rememberSaveable { mutableStateOf(false) }
    if (choosingTemplate) {
        TemplateSheet(
            index = vault.index,
            reading = vault.reading,
            folder = templatesFolder(),
            onPick = {
                choosingTemplate = false
                onCapture(it, null)
            },
            onDismiss = { choosingTemplate = false },
        )
    }

    // Lo que se crea desde el panel: un tag, que es su página, y una plantilla.
    val context = LocalContext.current
    var namingTag by rememberSaveable { mutableStateOf(false) }
    var namingTemplate by rememberSaveable { mutableStateOf(false) }
    val tagCreated = stringResource(R.string.tag_created)
    val writeFailed = stringResource(R.string.error_write)
    fun goToTag(name: String) {
        namingTag = false
        fromDrawer(HomeStack().goTo(NoteSource.Tagged(name)))
    }
    if (namingTag) {
        val index = vault.index ?: VaultIndex.EMPTY
        NewTagDialog(
            index = index,
            onCreate = { name ->
                namingTag = false
                scope.launch {
                    val error = createTagPage(context, tree, name)
                    if (error != null) {
                        drawer.close()
                        snackbar.showSnackbar(writeFailed.format(error), duration = SnackbarDuration.Long)
                    } else {
                        vault.refresh()
                        goToTag(name)
                        snackbar.showSnackbar(tagCreated.format(name))
                    }
                }
            },
            onCustomize = { name ->
                namingTag = false
                // Uno que ya existía, por su nombre o por un alias, se cambia; no se crea.
                creatingTag = index.knownTag(name) == null
                customize(index.knownTag(name) ?: name)
            },
            onGo = ::goToTag,
            onDismiss = { namingTag = false },
        )
    }
    if (namingTemplate) {
        NewTemplateDialog(
            index = vault.index ?: VaultIndex.EMPTY,
            folder = templatesFolder(),
            onDone = {
                namingTemplate = false
                onNewTemplate(it)
            },
            onDismiss = { namingTemplate = false },
        )
    }

    // La nota del día: si está, se abre para editarla desde el final; si no, se
    // empieza en la captura, que la crea al guardar.
    fun openToday() {
        val index = vault.index ?: return
        val drafts = CaptureDraft(context, CaptureDraft.Kind.Daily)
        // Primero lo que quedó sin guardar, aunque sea de otro día.
        val unsaved = drafts.load().takeIf { it.text.isNotBlank() }
        val settings = daily()
        val path = settings.path(ZonedDateTime.now()) ?: DailyNote().path(ZonedDateTime.now())!!
        val existing = DailyNote.find(index, unsaved?.name ?: path)
        when {
            existing == null || unsaved != null && !editNotes() -> onDaily(path, settings.template)
            // Con el ajuste apagado, ahí mismo se explica.
            unsaved == null -> startNote(existing, NoteStart.Edit)
            else -> scope.launch {
                // La nota llegó mientras tanto: lo escrito pasa a ser algo por agregarle.
                withContext(Editing.disk) { Appending.get(context).keep(Appending.uri(tree, existing), unsaved.text) }
                drafts.save(Writing(""))
                startNote(existing, NoteStart.Append)
            }
        }
    }

    val missingFormat = stringResource(R.string.link_missing)

    @Composable
    fun ListPane(modifier: Modifier) {
        val place = stack.list
        val listStack = HomeStack(stack.places.dropLastWhile { it !is Place.Notes })
        scrolls.SaveableStateProvider(scrollKey(listStack)) {
            NoteListPane(
                title = placeTitle(place),
                place = place,
                notes = lists[place],
                vault = vault,
                pinned = pinned,
                opened = (stack.current as? Place.Note)?.id,
                onOpen = { stack = stack.show(it) },
                onTogglePin = pins::toggle,
                onTrash = { trash.ask(it.id, it.path) },
                onMenu = { scope.launch { drawer.open() } },
                // Solo si se llegó desde una nota: a las demás listas se va por el panel.
                onBack = if (listStack.places.size > 1) ::back else null,
                onSearch = onSearch,
                onCustomizeTag = ::customize,
                onCapture = {
                    // En la lista de un tag, con la plantilla que pida su página.
                    val tag = ((place as? Place.Notes)?.source as? NoteSource.Tagged)?.name
                    val template = tag?.let { vault.index?.templateOf(it) }
                    onCapture(template, tag?.takeIf { template != null }?.let { vault.index?.knownTag(it) ?: it })
                },
                onDaily = ::openToday,
                onTemplates = { choosingTemplate = true },
                snackbar = snackbar,
                modifier = modifier,
            )
        }
    }

    @Composable
    fun NotePane(id: String, modifier: Modifier) {
        scrolls.SaveableStateProvider(scrollKey(stack)) {
            BrowsedNote(
                vault = vault,
                id = id,
                pins = pins,
                snackbar = snackbar,
                start = start.takeIf { startIn == id },
                onStarted = {
                    startIn = null
                    start = null
                },
                onSettings = { stack = stack.open(Place.Settings) },
                onTrash = { trash.ask(it.id, it.path) },
                onBack = ::back,
                // Por su alias lleva al tag, con el nombre del tag.
                onTag = { stack = stack.open(Place.Notes(NoteSource.Tagged(vault.index?.knownTag(it) ?: it))) },
                onLink = { target ->
                    val note = vault.index?.let { it.resolve(target, it.note(id)?.path.orEmpty()) }
                    if (note != null) {
                        stack = stack.open(Place.Note(note.id))
                    } else {
                        scope.launch { snackbar.showSnackbar(missingFormat.format(target)) }
                    }
                },
                onOpen = { stack = stack.open(Place.Note(it)) },
                modifier = modifier,
            )
        }
    }

    val open = stack.current as? Place.Note
    val layout = rememberPaneLayout()
    ModalNavigationDrawer(
        drawerState = drawer,
        // En una nota, arrastrar es seleccionar texto o recorrer sus tags.
        gesturesEnabled = drawer.isOpen || open == null,
        drawerContent = {
            HomeDrawer(
                folderName = SafNoteFolder.label(tree),
                index = vault.index,
                current = stack.list,
                onHome = { fromDrawer(HomeStack()) },
                onSource = { fromDrawer(HomeStack().goTo(it)) },
                onNewTag = { namingTag = true },
                onCustomizeTag = ::customize,
                templatesFolder = templatesFolder(),
                onTemplate = {
                    scope.launch { drawer.close() }
                    onCapture(it, null)
                },
                onNewTemplate = { namingTemplate = true },
                onSettings = { fromDrawer(stack.open(Place.Settings)) },
            )
        },
    ) {
        if (layout.twoPanes) {
            Row(Modifier.fillMaxSize()) {
                ListPane(Modifier.width(layout.listWidth))
                VerticalDivider()
                Box(Modifier.weight(1f)) {
                    if (open != null) NotePane(open.id, Modifier) else NoNoteOpen()
                }
            }
        } else if (open != null) {
            NotePane(open.id, Modifier)
        } else {
            ListPane(Modifier)
        }
    }
}

/**
 * Crea la página vacía de un tag, como el escritorio. Si justo apareció, el tag
 * ya existe, que es lo que se quería. Devuelve por qué no se pudo, o `null`.
 */
private suspend fun createTagPage(context: Context, tree: Uri, name: String): String? = withContext(Dispatchers.IO) {
    try {
        NewFile.create(SafNoteFolder(context.contentResolver, tree).subfolder(Vaults.tagsFolder(context, tree)), name, "")
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // IOException, o lo que relance el proveedor de la carpeta.
        e.message ?: e.javaClass.simpleName
    }
}

/**
 * Las notas de cada lista visitada. Se ordenan fuera del hilo principal, y las
 * de antes se siguen viendo mientras tanto: así volver a una lista la muestra
 * donde estaba.
 */
@Composable
private fun rememberNoteLists(tree: Uri, index: VaultIndex?, pinned: List<String>, place: Place): Map<Place, HomeNotes> {
    val lists = remember(tree) { mutableStateMapOf<Place, HomeNotes>() }
    LaunchedEffect(lists, index, pinned, place) {
        if (index == null) return@LaunchedEffect
        val notes = withContext(Dispatchers.Default) {
            val source = (place as? Place.Notes)?.source
            val notes = if (source == null) index.home(pinned) else HomeNotes(emptyList(), index.notes(source))
            (notes.pinned + notes.recent.take(VISIBLE_ROWS)).forEach { it.excerpt }
            notes
        }
        lists[place] = notes
        // Los demás, antes de que se llegue a ellos.
        withContext(Dispatchers.Default) {
            for (row in notes.recent) {
                ensureActive()
                row.excerpt
            }
        }
    }
    return lists
}

@Composable
private fun placeTitle(place: Place): String = when (val source = (place as? Place.Notes)?.source) {
    null -> stringResource(R.string.home)
    NoteSource.Inbox -> stringResource(R.string.inbox)
    is NoteSource.Tagged -> "#${source.name}"
    is NoteSource.InFolder -> source.path.substringAfterLast('/').ifEmpty { stringResource(R.string.all_notes) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteListPane(
    title: String,
    place: Place,
    notes: HomeNotes?,
    vault: VaultState,
    pinned: List<String>,
    opened: String?,
    onOpen: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onTrash: (NoteRow) -> Unit,
    onMenu: () -> Unit,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    onCustomizeTag: (String) -> Unit,
    onCapture: () -> Unit,
    onDaily: () -> Unit,
    onTemplates: () -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    } else {
                        IconButton(onClick = onMenu) {
                            Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.open_menu))
                        }
                    }
                },
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    val tag = ((place as? Place.Notes)?.source as? NoteSource.Tagged)?.name
                    if (tag != null) {
                        IconButton(onClick = { onCustomizeTag(tag) }) {
                            Icon(painterResource(R.drawable.ic_palette), contentDescription = stringResource(R.string.tag_customize))
                        }
                    }
                    IconButton(onClick = onSearch) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search))
                    }
                },
            )
        },
        floatingActionButton = {
            NewNoteButton(onCapture = onCapture, onTemplates = onTemplates)
        },
        // Con una nota abierta al lado, el aviso sale en ella.
        snackbarHost = { if (opened == null) SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (place == Place.Home) DailyRow(onDaily)
            NoteList(
                place = place,
                notes = notes,
                vault = vault,
                pinned = pinned,
                opened = opened,
                onOpen = onOpen,
                onTogglePin = onTogglePin,
                onTrash = onTrash,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BrowsedNote(
    vault: VaultState,
    id: String,
    pins: PinnedNotes,
    snackbar: SnackbarHostState,
    start: NoteStart?,
    onStarted: () -> Unit,
    onSettings: () -> Unit,
    onTrash: (IndexedNote) -> Unit,
    onBack: () -> Unit,
    onTag: (String) -> Unit,
    onLink: (String) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier,
) {
    val index = vault.index
    if (index == null) {
        // La caché todavía se está leyendo (el sistema mató la app con la nota abierta).
        Surface(modifier.fillMaxSize()) {}
        return
    }
    val note = index.note(id)
    NoteScreen(
        note = note,
        vault = vault,
        onBack = onBack,
        onTag = onTag,
        onLink = onLink,
        onOpen = onOpen,
        snackbar = snackbar,
        actions = {
            if (note != null) {
                ConflictButton(index, note.path, onOpen)
                PinButton(pins, note.path)
            }
        },
        onSettings = onSettings,
        onTrash = onTrash,
        start = start,
        onStarted = onStarted,
        modifier = modifier,
    )
}

/** Dónde quedó el audio si se salió de la captura grabando, o si la app se cerró a mitad: se avisa en lo primero que se vea. */
@Composable
private fun LeaveNotices(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        val notices = VoiceLeaveNotices.get(context.applicationContext)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            notices.items.collect { items ->
                if (items.isEmpty()) return@collect
                for (notice in notices.take()) launch { snackbar.showSnackbar(notice, duration = SnackbarDuration.Long) }
            }
        }
    }
}
