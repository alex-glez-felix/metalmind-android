package io.github.alexglezfelix.metalmind

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.Capture
import io.github.alexglezfelix.metalmind.core.CaptureResult
import io.github.alexglezfelix.metalmind.core.CaptureTemplate
import io.github.alexglezfelix.metalmind.core.DailyNote
import io.github.alexglezfelix.metalmind.core.NewFile
import io.github.alexglezfelix.metalmind.core.NoteContent
import io.github.alexglezfelix.metalmind.core.NoteName
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.SharedText
import io.github.alexglezfelix.metalmind.core.StartScreen
import io.github.alexglezfelix.metalmind.core.Transcript
import io.github.alexglezfelix.metalmind.core.VaultIndex
import io.github.alexglezfelix.metalmind.core.Writing
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Escribir una nota. Se abre desde Inicio, o directo con el widget, el tile, Compartir y el atajo de voz. */
class CaptureActivity : ComponentActivity() {
    private lateinit var entry: CaptureEntry

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = VaultSettings(applicationContext)
        val shared = sharedText(intent)
        val voice = intent.action == ACTION_VOICE
        val fromHome = intent.getBooleanExtra(CaptureLaunch.EXTRA_FROM_HOME, false)
        entry = CaptureEntry(
            shared,
            direct = !fromHome,
            template = intent.getStringExtra(CaptureLaunch.EXTRA_TEMPLATE).takeIf { fromHome },
            tag = intent.getStringExtra(CaptureLaunch.EXTRA_TAG).takeIf { fromHome },
            newTemplate = intent.getStringExtra(CaptureLaunch.EXTRA_NEW_TEMPLATE).takeIf { fromHome },
            daily = intent.getStringExtra(CaptureLaunch.EXTRA_DAILY).takeIf { fromHome },
        )
        setContent {
            MetalmindTheme {
                CaptureScreen(
                    settings = settings,
                    draft = remember { CaptureDraft(applicationContext, entry.kind) },
                    entry = entry,
                    startVoice = voice,
                    onHome = {
                        startActivity(HomeActivity.intent(this))
                        finish()
                    },
                    onLeave = ::leave,
                    onClose = ::finish,
                )
            }
        }
    }

    /** El widget o el tile, con esta captura ya abierta. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (entry.kind != CaptureDraft.Kind.Note) {
            // Se pidió escribir una nota, y aquí se escribe otra cosa: queda de borrador.
            startActivity(Intent(this, CaptureActivity::class.java).setAction(ACTION_CAPTURE))
            finish()
            return
        }
        entry.askedAgain()
    }

    /** A donde se estaba antes de abrir la captura directo, aunque debajo haya quedado Inicio de otra vez. */
    private fun leave() {
        if (!isTaskRoot) moveTaskToBack(true)
        finish()
    }

    /** El texto de "Compartir con Metalmind", o `null` si no se abrió así. */
    private fun sharedText(intent: Intent): String? {
        if (intent.action != Intent.ACTION_SEND) return null
        return SharedText.toNote(
            subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
        )
    }

    companion object {
        /** El widget, el tile y "Al abrir la app: Captura". */
        const val ACTION_CAPTURE = "io.github.alexglezfelix.metalmind.CAPTURA"

        /** El atajo "Nota de voz" del lanzador: abre la captura grabando. */
        const val ACTION_VOICE = "io.github.alexglezfelix.metalmind.VOZ"
    }
}

/**
 * Cómo se llegó a la captura: con el texto de "Compartir con Metalmind"
 * ([shared]) o sin él, y directo ([direct]) o desde Inicio, donde se pudo
 * elegir ya una plantilla ([template]) o la pidió el tag de la lista ([tag]).
 * Con [newTemplate], lo que se escribe es la plantilla de ese nombre y no una
 * nota; con [daily], la nota del día de esa ruta.
 */
@Stable
private class CaptureEntry(
    val shared: String?,
    direct: Boolean,
    val template: String?,
    val tag: String?,
    val newTemplate: String?,
    val daily: String?,
) {
    val kind: CaptureDraft.Kind = when {
        newTemplate != null -> CaptureDraft.Kind.Template
        daily != null -> CaptureDraft.Kind.Daily
        else -> CaptureDraft.Kind.Note
    }

    val isShare: Boolean get() = shared != null

    var direct by mutableStateOf(direct)
        private set

    private var asked = false

    fun askedAgain() {
        direct = true
        asked = true
    }

    /** Si se acaba de pedir la captura estando ya abierta. */
    fun takeAsked(): Boolean = asked.also { asked = false }
}

/** [CaptureTemplate], para que gire o reviva con la captura. */
private val appliedSaver = listSaver<CaptureTemplate?, String?>(
    save = { it?.run { listOf(before.text, before.name, filled.text, filled.name) }.orEmpty() },
    restore = { if (it.isEmpty()) null else CaptureTemplate(Writing(it[0]!!, it[1]), Writing(it[2]!!, it[3])) },
)

/** Lo que pasó al guardar, ya listo para mostrar. */
private sealed interface Outcome {
    data class Saved(val name: String) : Outcome
    data class Failed(val message: String) : Outcome
    data object FolderLost : Outcome
    data object TemplateTaken : Outcome

    /** La nota del día apareció mientras se escribía. */
    data object DailyTaken : Outcome
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureScreen(
    settings: VaultSettings,
    draft: CaptureDraft,
    entry: CaptureEntry,
    startVoice: Boolean,
    onHome: () -> Unit,
    onLeave: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var folder by remember { mutableStateOf(settings.folder) }
    // Los ajustes pueden haberla cambiado con la captura debajo.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { settings.folder?.let { folder = it } }
    val isTemplate = entry.newTemplate != null
    val isDaily = entry.daily != null
    val initial = remember {
        entry.shared?.let(::Writing) ?: draft.load().let {
            when {
                isTemplate -> it.copy(name = entry.newTemplate)
                // Lo que quedó sin guardar de otro día sigue siendo de ese día.
                isDaily -> it.copy(name = it.name ?: entry.daily)
                else -> it
            }
        }
    }
    // Con el cursor al final, para seguir escribiendo después de lo compartido o del borrador.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial.text, TextRange(initial.text.length)))
    }
    val text = field.text
    // El nombre del archivo, si lo pidió una plantilla; si no, sale del texto.
    var noteName by rememberSaveable { mutableStateOf(initial.name) }
    var applied by rememberSaveable(stateSaver = appliedSaver) { mutableStateOf(null) }
    if (text.isEmpty() && entry.kind == CaptureDraft.Kind.Note && (noteName != null || applied != null)) {
        // Se borró todo: es otra nota.
        SideEffect {
            noteName = null
            applied = null
        }
    }

    /** Lo escrito de verdad: una plantilla puesta y sin tocar no cuenta. */
    fun own(): Writing = Writing(field.text, noteName).let { applied?.own(it) ?: it }

    // La nota del día nace al escribir algo: la plantilla sola no la crea.
    val canSave = if (isDaily) own().text.isNotBlank() else text.isNotBlank()

    // Lo compartido no es el borrador: se guarda o se descarta en el momento.
    // Ya guardado y cerrándose, tampoco: el teclado puede entregar otra vez lo que componía.
    var closing by remember { mutableStateOf(false) }
    fun keepDraft() {
        if (!entry.isShare && !closing) draft.save(own())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { keepDraft() }
    // Atrás vuelve a donde se estaba: a Inicio, o fuera de la app si se abrió directo.
    BackHandler(enabled = entry.direct && !entry.isShare, onBack = onLeave)

    var saving by remember { mutableStateOf(false) }
    val otherDay = stringResource(R.string.daily_other_day)
    var folderLost by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val pickFolder = rememberFolderPicker(settings) {
        folder = it
        folderLost = false
    }

    val current = folder
    if (current == null) {
        ChooseFolder(lost = folderLost, onChoose = { pickFolder(null) })
        return
    }

    // El índice del vault (los tags, las notas para `[[` y, con dos paneles,
    // la búsqueda): primero el de la caché, enseguida; después, al día. Si no
    // se puede leer la carpeta, quedan los de la caché y el guardado dirá lo
    // que haga falta.
    val search = rememberSearchState(current)
    val pins = rememberPins(current)
    val tags = search.index ?: VaultIndex.EMPTY
    val captureFocus = remember { FocusRequester() }
    val completions = rememberCompletions(field, tags) { field = it }

    // La nota de voz: lo transcrito va donde está el cursor.
    val voice = rememberVoiceCapture(
        folder = current,
        onText = { transcript ->
            val done = Transcript.insert(field.text, field.selection.start, field.selection.end, transcript)
            field = TextFieldValue(done.text, TextRange(done.cursor))
            // Puede llegar con la app ya en segundo plano.
            keepDraft()
        },
        onMessage = { message -> scope.launch { snackbar.showSnackbar(message, duration = SnackbarDuration.Long) } },
    )
    VoiceDialogs(voice)
    if (isDaily && initial.name != entry.daily) {
        LaunchedEffect(Unit) { snackbar.showSnackbar(otherDay.format(DailyNote.title(initial.name.orEmpty())), duration = SnackbarDuration.Long) }
    }
    if (startVoice) LaunchedEffect(Unit) { voice.mic() }

    val away = rememberAway { stale ->
        val idle = text.isBlank() && entry.kind == CaptureDraft.Kind.Note && search.openNote == null && !voice.session.busy && voice.flow.step == VoiceStep.None
        when {
            // Con dos paneles, una nota abierta taparía la captura que se pidió.
            entry.takeAsked() -> search.closeNotes()
            stale && idle && !entry.isShare && settings.start == StartScreen.Home -> onHome()
        }
    }

    // Las plantillas: elegir una, quizá dar el nombre de la nota, y llenarla.
    var choosing by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    // La que nadie eligió, por la nota del día o por un tag, no se mete en un borrador que ya había.
    var pending by rememberSaveable { mutableStateOf(entry.template.takeIf { !isDaily && entry.tag == null || initial.text.isBlank() }) }
    // El tag que pidió la que se está poniendo; `null` si se eligió a mano.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var backToText by remember { mutableStateOf(false) }
    val wrapped = stringResource(R.string.template_wrapped)
    val undo = stringResource(R.string.undo)
    val problemFormat = stringResource(R.string.template_problem)
    val goneFormat = stringResource(R.string.template_gone)
    val tagGoneFormat = stringResource(R.string.template_gone_tag)
    val withoutTags = stringResource(R.string.template_without_tag)

    fun template(name: String): String? = NoteTemplate.find(tags, settings.templatesFolder, name)?.let { tags.note(it.id)?.text }

    /** El tag de una nota que empieza con esta plantilla: el que la pidió o, elegida a mano, el único que la pide. */
    fun tagsFor(name: String): List<String> = if (isDaily) emptyList() else listOfNotNull(asking ?: tags.tagsAskingFor(name).singleOrNull())

    fun fillTemplate(name: String, title: String?) {
        val source = template(name) ?: return
        val before = Triple(field, noteName, applied)
        val base = own()
        val brings = tagsFor(name)
        val filled = NoteTemplate.fill(source, title.orEmpty(), ZonedDateTime.now(), base.text, brings)
        // La del día ya tiene su lugar.
        noteName = if (isDaily) base.name else title ?: base.name
        applied = CaptureTemplate(base, Writing(filled.text, noteName))
        field = TextFieldValue(filled.text, TextRange(filled.cursor))
        backToText = true
        scope.launch {
            if (filled.problems.isNotEmpty()) {
                val written = filled.problems.distinct().joinToString(" ")
                snackbar.showSnackbar(problemFormat.format(written), duration = SnackbarDuration.Long)
            }
            if (filled.withoutTags) snackbar.showSnackbar(withoutTags.format(brings.joinToString(" ") { "#$it" }), duration = SnackbarDuration.Long)
            if (base.text.isBlank() || field.text != filled.text) return@launch
            // Si se sigue escribiendo, deshacer se llevaría lo nuevo: el aviso se va.
            val typing = launch {
                snapshotFlow { field.text }.first { it != filled.text }
                snackbar.currentSnackbarData?.dismiss()
            }
            val result = snackbar.showSnackbar(wrapped, actionLabel = undo, duration = SnackbarDuration.Long)
            typing.cancel()
            if (result == SnackbarResult.ActionPerformed && field.text == filled.text) {
                field = before.first
                noteName = before.second
                applied = before.third
            }
        }
    }

    fun useTemplate(name: String) {
        val source = template(name)
        when {
            source == null -> {
                val tag = asking
                backToText = true
                scope.launch {
                    snackbar.showSnackbar(if (tag == null) goneFormat.format(name) else tagGoneFormat.format(tag, name), duration = SnackbarDuration.Long)
                }
            }
            isDaily -> fillTemplate(name, noteName?.let(DailyNote::title))
            NoteTemplate.asksTitle(source) -> naming = name
            else -> fillTemplate(name, null)
        }
    }

    pending?.let { name ->
        // La elegida en Inicio: su índice ya está en memoria, salvo si el sistema mató la app.
        LaunchedEffect(search.index, search.reading) {
            if (search.index == null || search.reading && template(name) == null) return@LaunchedEffect
            pending = null
            asking = entry.tag
            useTemplate(name)
        }
    }
    if (choosing) {
        TemplateSheet(
            index = search.index,
            reading = search.reading,
            folder = settings.templatesFolder,
            onPick = {
                choosing = false
                asking = null
                useTemplate(it)
            },
            onDismiss = {
                choosing = false
                backToText = true
            },
        )
    }
    naming?.let { name ->
        NoteNameDialog(
            template = name,
            index = tags,
            onDone = {
                naming = null
                fillTemplate(name, it)
            },
            onDismiss = {
                naming = null
                backToText = true
            },
        )
    }
    // Al cerrar la lista o el nombre, a escribir: cuando la ventana recupera el foco.
    val keyboard = LocalSoftwareKeyboardController.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(backToText, windowFocused) {
        if (!backToText || !windowFocused || search.openNote != null) return@LaunchedEffect
        captureFocus.requestFocus()
        keyboard?.show()
        backToText = false
    }

    // El nombre de la plantilla nueva se puede cambiar, si justo se tomó.
    var renaming by rememberSaveable { mutableStateOf(false) }
    if (renaming) {
        NewTemplateDialog(
            index = tags,
            folder = settings.templatesFolder,
            onDone = {
                renaming = false
                noteName = it
                backToText = true
            },
            onDismiss = {
                renaming = false
                backToText = true
            },
        )
    }

    val savedFormat = stringResource(R.string.saved)
    val templateSaved = stringResource(R.string.template_saved)
    val templateTaken = stringResource(R.string.template_taken)
    val changeName = stringResource(R.string.change_name)
    val dailyTaken = stringResource(R.string.daily_taken)
    val dailyTakenOff = stringResource(R.string.daily_taken_off)
    val writeErrorFormat = stringResource(R.string.error_write)
    val nameTakenFormat = stringResource(R.string.error_name_taken)

    fun save() {
        if (saving || !canSave) return
        saving = true
        val toSave = text
        val name = noteName
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    if (isTemplate) {
                        val templates = SafNoteFolder(context.contentResolver, current).subfolder(settings.templatesFolder)
                        if (!NewFile.create(templates, name!!, NewFile.template(toSave))) return@withContext Outcome.TemplateTaken
                        draft.saved(Writing(toSave))
                        return@withContext Outcome.Saved(name)
                    }
                    if (isDaily) {
                        val root = SafNoteFolder(context.contentResolver, current)
                        val folder = DailyNote.folder(name!!).let { if (it.isEmpty()) root else root.subfolder(it) }
                        if (!NewFile.create(folder, DailyNote.title(name), NoteContent.of(toSave))) return@withContext Outcome.DailyTaken
                        draft.saved(Writing(toSave))
                        return@withContext Outcome.Saved(DailyNote.title(name) + NoteName.EXTENSION)
                    }
                    // Los audios ya están en `recordings/` desde que se dejó de grabar.
                    when (val r = Capture.save(SafNoteFolder(context.contentResolver, current), toSave, LocalDateTime.now(), name)) {
                        is CaptureResult.Saved -> {
                            if (!entry.isShare) draft.saved(Writing(toSave, name))
                            Outcome.Saved(r.name)
                        }
                        is CaptureResult.NameTaken -> Outcome.Failed(nameTakenFormat.format(r.stem))
                        CaptureResult.Empty -> null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: SecurityException) {
                    Outcome.FolderLost
                } catch (e: Exception) {
                    // IOException, o lo que el proveedor de la carpeta relance tal
                    // cual (IllegalArgumentException si ya no existe,
                    // UnsupportedOperationException si no deja crear, …): nunca
                    // cerrar la app con el texto sin guardar.
                    Outcome.Failed(writeErrorFormat.format(e.message ?: e.javaClass.simpleName))
                }
            }
            saving = false
            when (outcome) {
                is Outcome.Saved -> {
                    // La nota nueva, en la búsqueda (con dos paneles se ve enseguida).
                    search.refresh()
                    val message = (if (isTemplate) templateSaved else savedFormat).format(outcome.name)
                    if (entry.isShare || entry.kind != CaptureDraft.Kind.Note) {
                        // Al cerrarse, la captura guarda lo que haya como borrador: ya no lo es.
                        if (!entry.isShare) {
                            draft.save(Writing(""))
                            closing = true
                        }
                        // Guardar devuelve a la app de donde se compartió, o a Inicio.
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        onClose()
                        return@launch
                    }
                    // Solo se borra si no se escribió nada más mientras se guardaba.
                    if (field.text == toSave) {
                        field = TextFieldValue()
                        noteName = null
                        applied = null
                    }
                    keepDraft()
                    snackbar.showSnackbar(message, duration = SnackbarDuration.Short)
                }
                Outcome.TemplateTaken -> {
                    val result = snackbar.showSnackbar(templateTaken, actionLabel = changeName, duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) renaming = true
                }
                Outcome.DailyTaken -> if (settings.editNotes) {
                    // Desde Inicio se abre la que llegó, con esto escrito al pie.
                    Toast.makeText(context, dailyTaken, Toast.LENGTH_LONG).show()
                    onClose()
                } else {
                    snackbar.showSnackbar(dailyTakenOff, duration = SnackbarDuration.Long)
                }
                is Outcome.Failed -> snackbar.showSnackbar(outcome.message, duration = SnackbarDuration.Long)
                Outcome.FolderLost -> {
                    settings.forget()
                    folderLost = true
                    folder = null
                }
                null -> {}
            }
        }
    }

    @Composable
    fun CapturePane(onSearch: () -> Unit, showSearch: Boolean, modifier: Modifier) {
        BoxWithConstraints(modifier) {
            val saveInToolbar = Panes.saveInToolbar(maxHeight.value)
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            when {
                                // Al compartir, Atrás vuelve a la otra app: aquí no hay a dónde ir.
                                entry.isShare -> {}
                                entry.direct -> IconButton(onClick = onHome) {
                                    Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.go_home))
                                }
                                else -> IconButton(onClick = onClose) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                                }
                            }
                        },
                        title = {
                            Text(
                                noteName?.let { DailyNote.title(it) + NoteName.EXTENSION } ?: SafNoteFolder.label(current),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            if (entry.kind == CaptureDraft.Kind.Note) {
                                IconButton(onClick = { choosing = true }) {
                                    Icon(painterResource(R.drawable.ic_template), contentDescription = stringResource(R.string.template_choose))
                                }
                            }
                            // Con dos paneles la búsqueda ya está a la izquierda.
                            if (!isTemplate) VoiceButton(voice)
                            if (showSearch) {
                                IconButton(onClick = onSearch) {
                                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search))
                                }
                            }
                        },
                    )
                },
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    CaptureToolbar(
                        suggestions = when {
                            completions != null -> completions
                            isTemplate -> {
                                {
                                    TemplateVariables { variable ->
                                        val (start, end) = field.selection.min to field.selection.max
                                        field = TextFieldValue(text.replaceRange(start, end, variable), TextRange(start + variable.length))
                                    }
                                }
                            }
                            else -> null
                        },
                        onFormat = { field = it.apply(field) },
                        // Una lambda y no `::save`: Compose da por iguales dos referencias
                        // aunque hayan capturado otro texto, y guardaría el de antes.
                        onSave = if (canSave && saveInToolbar) ({ save() }) else null,
                    )
                },
                floatingActionButton = {
                    if (canSave && !saveInToolbar) {
                        FloatingActionButton(onClick = ::save) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.save))
                        }
                    }
                },
            ) { padding ->
                CaptureField(
                    value = field,
                    onValueChange = { field = continueList(field, it) },
                    onSave = ::save,
                    onSearch = onSearch,
                    onFormat = { field = it.apply(field) },
                    focus = captureFocus,
                    placeholder = stringResource(
                        when (entry.kind) {
                            CaptureDraft.Kind.Note -> R.string.placeholder
                            CaptureDraft.Kind.Template -> R.string.template_placeholder
                            CaptureDraft.Kind.Daily -> R.string.daily_placeholder
                        },
                    ),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    val layout = rememberPaneLayout()
    if (!layout.twoPanes) {
        // Si la ventana se achicó con una nota abierta, en un panel no se vería
        // y Atrás cerraría la app: se cierra.
        if (search.opened.isNotEmpty()) LaunchedEffect(Unit) { search.closeNotes() }
        CapturePane(
            onSearch = {
                away.goInside()
                context.startActivity(Intent(context, SearchActivity::class.java))
            },
            showSearch = true,
            modifier = Modifier.imePadding(),
        )
        return
    }

    // Dos paneles: la búsqueda a la izquierda; a la derecha la nota abierta
    // o, si no hay ninguna, la captura.
    BackHandler(enabled = search.opened.isNotEmpty()) { search.back() }
    Row(
        modifier = Modifier
            .imePadding()
            .fillMaxSize()
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    // Ctrl+K a la búsqueda, Ctrl+N a una nota nueva. Esc
                    // cierra la nota abierta o vuelve a la captura, nunca
                    // la app (sin manejarlo, Android lo toma como atrás).
                    it.key == Key.K && it.isCtrlPressed -> search.fieldFocus.requestFocus()
                    it.key == Key.N && it.isCtrlPressed -> toCapture(search, captureFocus)
                    it.key == Key.Escape -> if (!search.back()) captureFocus.requestFocus()
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
    ) {
        SearchPane(
            search,
            twoPanes = true,
            // Sin a dónde volver: la lupa dice qué es el campo.
            navigationIcon = {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            },
            autoFocus = false,
            modifier = Modifier.width(layout.listWidth),
        )
        VerticalDivider()
        // Enfocable: al tocar un resultado, el campo de la captura desaparece
        // y nada queda enfocado, así que los atajos del Row no llegarían. El
        // foco pasa aquí, salvo que esté en la búsqueda (sus flechas).
        val noteFocus = remember { FocusRequester() }
        Box(Modifier.weight(1f).focusRequester(noteFocus).focusable()) {
            val open = search.openNote
            if (open != null) {
                OpenNote(search, current, pins)
                LaunchedEffect(open) { if (!search.fieldFocused) noteFocus.requestFocus() }
            } else {
                CapturePane(
                    onSearch = { search.fieldFocus.requestFocus() },
                    showSearch = false,
                    modifier = Modifier,
                )
            }
        }
    }
}

/**
 * A la captura: cierra las notas abiertas. El campo pide el foco solo al
 * volver a aparecer; si ya se veía, se lo da aquí.
 */
private fun toCapture(search: SearchState, captureFocus: FocusRequester) {
    if (search.openNote != null) search.closeNotes() else captureFocus.requestFocus()
}

@Composable
private fun CaptureField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSave: () -> Unit,
    onSearch: () -> Unit,
    focus: FocusRequester,
    placeholder: String,
    onFormat: (Format) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder) },
        // Enter escribe un salto de línea, también en el teclado en pantalla; se
        // guarda con el botón o, con teclado físico, Ctrl+Enter. Ctrl+K abre
        // la búsqueda (con dos paneles, va a su campo); los atajos de formato,
        // en Format.forShortcut.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = modifier
            .focusRequester(focus)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown || !it.isCtrlPressed) return@onPreviewKeyEvent false
                Format.forShortcut(it)?.let { format ->
                    onFormat(format)
                    return@onPreviewKeyEvent true
                }
                when (it.key) {
                    Key.Enter -> onSave()
                    Key.K -> onSearch()
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
    )
}
