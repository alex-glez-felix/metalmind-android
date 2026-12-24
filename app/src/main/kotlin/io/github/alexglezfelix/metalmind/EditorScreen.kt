package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.alexglezfelix.metalmind.core.EditResult
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.Rewrite
import io.github.alexglezfelix.metalmind.core.VaultIndex
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Una nota entera para editarla, con el markdown a la vista. Se guarda al salir
 * de la nota o de la app, y con ✓ sin salir. [onClose] vuelve a leerla.
 */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun EditorScreen(
    session: EditorSession,
    title: String,
    index: VaultIndex,
    snackbar: SnackbarHostState,
    onSaved: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by rememberUpdatedState(onSaved)

    LaunchedEffect(session) { session.field.focus() }
    LaunchedEffect(session) { snapshotFlow { session.field.changes }.drop(1).collect { session.edited() } }
    LaunchedEffect(session) { snapshotFlow { session.field.changes }.drop(1).debounce(DRAFT_MS).collect { session.keep() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { session.keep() }

    // El choque que se está resolviendo, y si se venía saliendo de la nota.
    var conflict by remember(session) { mutableStateOf<EditorResult.Conflict?>(null) }
    var leaveAfter by remember(session) { mutableStateOf(false) }

    // Con la nota en otra pantalla, esta ya no guarda ni cierra nada.
    val owner = remember(session) { session.owner }
    fun mine() = session.owner === owner

    // Al salir de la app. El aviso espera a que se vuelva ([EditorNotices]).
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (mine()) Editing.scope.launch {
            val result = session.save() ?: return@launch
            saved()
            if (result is EditorResult.Conflict && conflict != null) {
                // Ya se está viendo. Si llegó otra cosa, lo elegido era para otra nota.
                if (conflict?.theirs?.contentEquals(result.theirs) == false) conflict = result
            } else {
                Editing.tell(session.note, result)
            }
        }
    }
    // Al irse a otra nota sin pasar por Atrás (con dos paneles, por ejemplo).
    DisposableEffect(session) {
        onDispose {
            if (!mine()) return@onDispose
            session.owner = null
            session.keep()
            Editing.scope.launch {
                val result = session.save()
                if (result != null) saved()
                Editing.tell(session.note, result, title)
                Editing.release(session)
            }
        }
    }

    // `{ leave() }` y no `::leave`: Compose da por iguales dos `::leave` aunque capturen otras cosas.
    // Con lo escrito solo en la pantalla no se cierra, por mucho que se pida.
    var stuck by remember(session) { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        leaving = true
        Editing.scope.launch {
            val result = session.save()
            if (result != null) saved()
            leaving = false
            if (!mine()) return@launch
            if (result is EditorResult.Conflict) {
                Editing.tell(session.note, null)
                conflict = result
                leaveAfter = true
                return@launch
            }
            if (session.onlyHere) {
                stuck = true
                return@launch
            }
            onClose()
            Editing.tell(session.note, result)
        }
    }
    BackHandler(onBack = { leave() })
    if (stuck) {
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { stuck = false },
            title = { Text(stringResource(R.string.editor_stuck)) },
            text = { Text(stringResource(R.string.editor_stuck_explain)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        stuck = false
                        leave()
                    },
                ) { Text(stringResource(R.string.editor_retry)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val copied = try {
                            clipboard.setText(AnnotatedString(session.field.text))
                            true
                        } catch (_: RuntimeException) {
                            // Más de lo que Android deja pasar entre apps.
                            false
                        }
                        stuck = false
                        scope.launch { snackbar.showSnackbar(context.getString(if (copied) R.string.editor_copied else R.string.editor_copy_failed)) }
                    },
                ) { Text(stringResource(R.string.editor_copy_all)) }
            },
        )
    }
    fun save() {
        scope.launch {
            val result = session.save()
            if (result != null) saved()
            // Si choca, se ve aquí mismo: sin aviso.
            Editing.tell(session.note, result.takeIf { it !is EditorResult.Conflict })
            if (result is EditorResult.Conflict) {
                conflict = result
            } else if (result is EditorResult.Saved && result.joined == null) {
                snackbar.showSnackbar(context.getString(R.string.editor_saved), duration = SnackbarDuration.Short)
            }
        }
    }

    // Desde el aviso de que choca.
    val resolving by Editing.resolving.collectAsState()
    LaunchedEffect(session, resolving) {
        if (resolving != session.note) return@LaunchedEffect
        Editing.resolving.value = null
        save()
    }

    conflict?.let { shown ->
        ConflictScreen(
            conflict = shown,
            title = title,
            saving = session.saving,
            snackbar = snackbar,
            onSave = { choices ->
                Editing.scope.launch {
                    val result = session.save(Rewrite.Answers(NoteVersion.of(shown.theirs), choices))
                    if (result != null) saved()
                    if (result is EditorResult.Conflict) {
                        // Cambió otra vez entretanto: las respuestas eran para otra nota.
                        conflict = result
                        snackbar.showSnackbar(context.getString(R.string.merge_again), duration = SnackbarDuration.Long)
                        return@launch
                    }
                    conflict = null
                    val done = result == null || result is EditorResult.Saved
                    if (done) Editing.tell(session.note, null)
                    if (done && leaveAfter) onClose()
                    leaveAfter = false
                    snackbar.showSnackbar(
                        if (done) context.getString(R.string.editor_saved) else message(context, result).orEmpty(),
                        duration = if (done) SnackbarDuration.Short else SnackbarDuration.Long,
                    )
                }
            },
            onLater = {
                conflict = null
                if (leaveAfter) if (session.onlyHere) stuck = true else onClose()
                leaveAfter = false
            },
            onSeparate = {
                Editing.scope.launch {
                    val tree = VaultSettings(context).folder ?: return@launch
                    val message = try {
                        val name = session.saveApart(context, tree)
                        conflict = null
                        saved()
                        onClose()
                        context.getString(R.string.saved, name)
                    } catch (e: IOException) {
                        context.getString(R.string.error_write, e.message)
                    }
                    snackbar.showSnackbar(message, duration = SnackbarDuration.Long)
                }
            },
            modifier = modifier,
        )
        return
    }

    var discarding by rememberSaveable { mutableStateOf(false) }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text(stringResource(R.string.editor_discard)) },
            text = { Text(stringResource(R.string.editor_discard_explain)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        discarding = false
                        scope.launch {
                            try {
                                session.discard()
                                Editing.tell(session.note, null)
                                onClose()
                            } catch (_: IOException) {
                                snackbar.showSnackbar(context.getString(R.string.editor_discard_failed), duration = SnackbarDuration.Long)
                            }
                        }
                    },
                ) { Text(stringResource(R.string.editor_discard_confirm)) }
            },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    BoxWithConstraints(modifier.imePadding()) {
        // Acostado y con el teclado, la barra de arriba no dejaría dónde escribir.
        val short = maxHeight < SHORT
        Scaffold(
            topBar = {
                if (!short) TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { leave() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    },
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    actions = {
                        IconButton(onClick = session.field::undo, enabled = session.field.canUndo) {
                            Icon(painterResource(R.drawable.ic_undo), contentDescription = stringResource(R.string.undo))
                        }
                        IconButton(onClick = session.field::redo, enabled = session.field.canRedo) {
                            Icon(painterResource(R.drawable.ic_redo), contentDescription = stringResource(R.string.redo))
                        }
                        IconButton(onClick = { save() }, enabled = session.dirty && !session.saving) {
                            Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save))
                        }
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.editor_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.editor_discard)) },
                                    enabled = session.dirty,
                                    onClick = {
                                        menu = false
                                        discarding = true
                                    },
                                )
                            }
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                CaptureToolbar(
                    rememberSuggestions(session.field, index),
                    onFormat = session.field::format,
                    onSave = if (short && session.dirty && !session.saving) ({ save() }) else null,
                )
            },
        ) { padding ->
            EditorField(session.field, onSave = { save() }, Modifier.padding(padding).fillMaxSize())
        }
    }
}

/**
 * Cómo salió lo que se guardó, en la pantalla que esté a la vista: puede ser
 * de una nota que ya se cerró. Una mezcla se puede separar desde aquí;
 * [onOpen] vuelve a esa nota.
 */
@Composable
fun EditorNotices(tree: Uri, snackbar: SnackbarHostState, onChanged: () -> Unit, onOpen: (id: String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val changed by rememberUpdatedState(onChanged)
    val open by rememberUpdatedState(onOpen)
    val scope = rememberCoroutineScope()
    LaunchedEffect(tree, snackbar, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Los de otra carpeta esperan a que se vuelva a ella. El que deja de valer se quita.
            Editing.notices.map { all -> all.firstOrNull { Appending.id(tree, it.note) != null } }.distinctUntilChanged().collectLatest { notice ->
                if (notice == null) return@collectLatest
                val joined = (notice.result as? EditorResult.Saved)?.joined
                val conflict = notice.result is EditorResult.Conflict
                val message = message(context, notice.result).orEmpty()
                val answer = snackbar.showSnackbar(
                    if (notice.name.isNullOrEmpty()) message else context.getString(R.string.editor_about, notice.name, message),
                    actionLabel = when {
                        joined != null -> context.getString(R.string.editor_unjoin)
                        conflict -> context.getString(R.string.merge_see)
                        else -> null
                    },
                    withDismissAction = conflict,
                    // Un choque, hasta que se vea o se cierre: si se fuera, parecería que se guardó.
                    duration = if (conflict) SnackbarDuration.Indefinite else SnackbarDuration.Long,
                )
                if (conflict && answer == SnackbarResult.ActionPerformed) {
                    Editing.wanted.value = Editing.Wanted(notice.note, resolve = true)
                    Appending.id(tree, notice.note)?.let(open)
                }
                if (joined != null && answer == SnackbarResult.ActionPerformed) scope.launch {
                    val undone = Editing.separate(context, joined)
                    changed()
                    if (undone) {
                        Editing.wanted.value = Editing.Wanted(notice.note, resolve = false)
                        Appending.id(tree, notice.note)?.let(open)
                    }
                    snackbar.showSnackbar(context.getString(if (undone) R.string.editor_undone else R.string.editor_undo_failed), duration = SnackbarDuration.Long)
                }
                // Hasta aquí: si se salió de la app con el aviso puesto, sale otra vez al volver.
                Editing.told(notice)
            }
        }
    }
}

/** Lo que hay que saber de cómo se guardó; `null` si salió bien y nada más. */
private fun message(context: Context, result: EditorResult?): String? = when (result) {
    null -> null
    is EditorResult.Saved -> if (result.joined != null) context.getString(R.string.editor_joined) else null
    is EditorResult.Conflict -> context.getString(if (result.kept) R.string.editor_conflict else R.string.editor_only_here)
    EditorResult.Gone -> context.getString(R.string.editor_gone)
    is EditorResult.NotEditable -> notEditable(context, result.reason)
    is EditorResult.NotSaved -> if (!result.kept) context.getString(R.string.editor_only_here) else result.cause?.let { context.getString(R.string.editor_failed_because, it) } ?: context.getString(R.string.editor_failed)
}

fun notEditable(context: Context, reason: EditResult.Reason): String =
    context.getString(
        when (reason) {
            EditResult.Reason.TooBig -> R.string.append_too_big
            EditResult.Reason.NotText -> R.string.append_not_text
            EditResult.Reason.Frontmatter -> R.string.tag_page_locked
        },
    )

private const val DRAFT_MS = 1000L

/** Menos alto que esto no caben las dos barras y unos renglones. */
private val SHORT = 320.dp
