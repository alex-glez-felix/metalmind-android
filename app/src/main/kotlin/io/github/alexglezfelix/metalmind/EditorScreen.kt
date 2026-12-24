package io.github.alexglezfelix.metalmind

import android.content.Context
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.EditResult
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.Rewrite
import io.github.alexglezfelix.metalmind.core.VaultIndex
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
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
    var conflict by remember { mutableStateOf<EditorResult.Conflict?>(null) }
    var leaveAfter by remember { mutableStateOf(false) }

    /** Qué decir de cómo salió; con `null`, nada. */
    suspend fun tell(result: EditorResult?) {
        if (result is EditorResult.Conflict) {
            // Al volver a la app: se avisa y no se abre nada solo. Hasta que se
            // vea o se cierre: si se fuera, parecería que se guardó.
            val answer = snackbar.showSnackbar(
                context.getString(R.string.editor_conflict),
                actionLabel = context.getString(R.string.merge_see),
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
            if (answer == SnackbarResult.ActionPerformed) conflict = result
            return
        }
        val message = message(context, result) ?: return
        val joined = (result as? EditorResult.Saved)?.joined
        val answer = snackbar.showSnackbar(
            message,
            actionLabel = if (joined != null) context.getString(R.string.editor_unjoin) else null,
            duration = SnackbarDuration.Long,
        )
        if (joined != null && answer == SnackbarResult.ActionPerformed) {
            val undone = session.undo(joined)
            saved()
            snackbar.showSnackbar(context.getString(if (undone) R.string.editor_undone else R.string.editor_undo_failed), duration = SnackbarDuration.Long)
        }
    }

    // Al salir de la app. El aviso espera a que se vuelva.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        Editing.scope.launch {
            val result = session.save() ?: return@launch
            saved()
            scope.launch { tell(result) }
        }
    }
    // Al irse a otra nota sin pasar por Atrás (con dos paneles, por ejemplo).
    DisposableEffect(session) {
        onDispose {
            session.keep()
            Editing.scope.launch { if (session.save() != null) saved() }
        }
    }

    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        leaving = true
        Editing.scope.launch {
            val result = session.save()
            if (result != null) saved()
            leaving = false
            if (result is EditorResult.Conflict) {
                conflict = result
                leaveAfter = true
                return@launch
            }
            onClose()
            // La pantalla de lectura sigue ahí para decirlo.
            message(context, result)?.let { text -> snackbar.showSnackbar(text, duration = SnackbarDuration.Long) }
        }
    }
    BackHandler(onBack = ::leave)
    fun save() {
        scope.launch {
            val result = session.save()
            if (result != null) saved()
            if (result is EditorResult.Conflict) {
                conflict = result
            } else if (result is EditorResult.Saved && result.joined == null) {
                snackbar.showSnackbar(context.getString(R.string.editor_saved), duration = SnackbarDuration.Short)
            } else {
                tell(result)
            }
        }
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
                if (leaveAfter) onClose()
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
                            session.discard()
                            onClose()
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
                        IconButton(onClick = ::leave) {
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
            EditorField(session.field, onSave = ::save, Modifier.padding(padding).fillMaxSize())
        }
    }
}

/** Lo que hay que saber de cómo se guardó; `null` si salió bien y nada más. */
private fun message(context: Context, result: EditorResult?): String? = when (result) {
    null -> null
    is EditorResult.Saved -> if (result.joined != null) context.getString(R.string.editor_joined) else null
    is EditorResult.Conflict -> context.getString(R.string.editor_conflict)
    EditorResult.Gone -> context.getString(R.string.editor_gone)
    is EditorResult.NotEditable -> notEditable(context, result.reason)
    is EditorResult.NotSaved -> result.cause?.let { context.getString(R.string.editor_failed_because, it) } ?: context.getString(R.string.editor_failed)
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
