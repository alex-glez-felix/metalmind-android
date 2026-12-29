package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteName
import io.github.alexglezfelix.metalmind.core.NoteTrash
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.RestoreResult
import io.github.alexglezfelix.metalmind.core.TrashResult
import io.github.alexglezfelix.metalmind.core.TrashedNote
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mandar notas a la papelera del vault ([NoteTrash]) y regresarlas; solo con
 * [VaultSettings.editNotes]. Lo empezado termina, y se dice, aunque la pantalla
 * ya no esté. Va en el mismo hilo que todo lo que escribe en notas: lo que se
 * estuviera guardando en ella acaba antes.
 */
object Trashing {
    class Note(val tree: Uri, val id: String, val path: String) {
        val title: String get() = path.substringAfterLast('/').removeSuffix(NoteName.EXTENSION)
        val uri: String get() = Appending.uri(tree, id)
    }

    /** Lo que se contesta a quien quiere mandar una nota. */
    sealed interface Asking {
        val note: Note

        /** ¿Seguro? Vale para la nota como está ahora, [version]. */
        class Confirm(override val note: Note, val version: NoteVersion) : Asking

        /** Tiene algo escrito que todavía no está en ella; se ve abriéndola en [where]. */
        class Unsaved(override val note: Note, val where: NoteStart) : Asking

        /** No se permite modificar notas. */
        class Off(override val note: Note) : Asking
    }

    /** Lo que hay que decir de [note]; con [trashed], se puede regresar a su sitio. [again], si ya se intentó. */
    class Notice(val note: Note, val message: String, val trashed: TrashedNote? = null, val again: Boolean = false)

    /** Algo cambió en el vault; con [sent], la nota ya no está en él. */
    class Change(val note: Note, val sent: Boolean)

    private val pending = MutableStateFlow<Notice?>(null)

    /** Lo último, en la pantalla que esté a la vista: también si se giró el teléfono entretanto. */
    val notice: StateFlow<Notice?> = pending.asStateFlow()

    private val changed = MutableSharedFlow<Change>(extraBufferCapacity = 16)
    val changes: SharedFlow<Change> = changed.asSharedFlow()

    fun told(notice: Notice) = pending.update { if (it === notice) null else it }

    /** Mira la nota antes de preguntar; `null` si no se puede, que se dice en un aviso. */
    suspend fun look(context: Context, note: Note): Asking? {
        if (!VaultSettings(context).editNotes) return Asking.Off(note)
        if (editing(note)) return Asking.Unsaved(note, NoteStart.Edit)
        return withContext(Editing.disk) {
            try {
                unsaved(context, note)?.let { return@withContext it }
                val version = trash(context, note).look(note.path)
                if (version == null) gone(context, note)
                version?.let { Asking.Confirm(note, it) }
            } catch (e: IOException) {
                tell(Notice(note, context.getString(R.string.trash_failed, e.message)))
                null
            } finally {
                Editing.refreshUnsaved()
            }
        }
    }

    /** Manda la nota si nada cambió desde [asked]; [onStopped], si entretanto apareció algo que lo impide. */
    fun send(context: Context, asked: Asking.Confirm, onStopped: (Asking) -> Unit) {
        val app = context.applicationContext
        val note = asked.note
        Editing.scope.launch {
            // Entre preguntar y contestar pudo pasar de todo, también en otra pantalla.
            if (!VaultSettings(app).editNotes) return@launch onStopped(Asking.Off(note))
            if (editing(note)) return@launch onStopped(Asking.Unsaved(note, NoteStart.Edit))
            val stopped = withContext(NonCancellable + Editing.disk) {
                try {
                    unsaved(app, note)?.let { return@withContext it }
                    when (val result = trash(app, note).send(note.path, asked.version)) {
                        is TrashResult.Sent -> {
                            changed.tryEmit(Change(note, sent = true))
                            tell(Notice(note, app.getString(R.string.trash_sent, note.title), result.note))
                        }
                        TrashResult.Changed -> {
                            changed.tryEmit(Change(note, sent = false))
                            tell(Notice(note, app.getString(R.string.trash_changed, note.title)))
                        }
                        TrashResult.Gone -> gone(app, note)
                    }
                } catch (e: IOException) {
                    changed.tryEmit(Change(note, sent = false))
                    tell(Notice(note, app.getString(R.string.trash_failed, e.message)))
                } finally {
                    Editing.refreshUnsaved()
                }
                null
            }
            if (stopped != null) onStopped(stopped)
        }
    }

    /** Regresa la nota de [notice] a su sitio. */
    fun restore(context: Context, notice: Notice) {
        val app = context.applicationContext
        val note = notice.note
        val trashed = notice.trashed ?: return
        if (!VaultSettings(app).editNotes) {
            tell(Notice(note, app.getString(R.string.trash_restore_off, note.title), trashed, again = true))
            return
        }
        Editing.scope.launch {
            withContext(NonCancellable + Editing.disk) {
                val result = access { trash(app, note).restore(trashed) }
                tell(
                    when (result) {
                        is RestoreResult.Restored -> Notice(
                            note,
                            if (result.path == note.path) app.getString(R.string.trash_restored, note.title) else app.getString(R.string.trash_restored_as, note.title, result.path),
                        )
                        is RestoreResult.Occupied -> Notice(note, app.getString(R.string.trash_occupied, note.title, result.note.at))
                        RestoreResult.Gone -> Notice(note, app.getString(R.string.trash_restore_gone, note.title))
                        is RestoreResult.Failed ->
                            Notice(note, app.getString(R.string.trash_restore_failed, note.title, result.note.at, result.cause), result.note, again = true)
                    },
                )
                changed.tryEmit(Change(note, sent = false))
            }
        }
    }

    /** Si se está editando con algo por guardar. Solo en el hilo principal. */
    private fun editing(note: Note) = Editing.session(note.uri)?.let { it.dirty || it.saving } == true

    /** Lo que quedó sin guardar en la app. Usa el disco. */
    private fun unsaved(context: Context, note: Note): Asking.Unsaved? = when (Editing.get(context).unsaved(note.uri)) {
        NoteEditing.Unsaved.InEditor -> Asking.Unsaved(note, NoteStart.Edit)
        NoteEditing.Unsaved.ToAppend -> Asking.Unsaved(note, NoteStart.Append)
        null -> null
    }

    private fun gone(context: Context, note: Note) {
        changed.tryEmit(Change(note, sent = false))
        tell(Notice(note, context.getString(R.string.note_gone)))
    }

    private fun tell(notice: Notice) {
        pending.value = notice
    }

    private fun trash(context: Context, note: Note) = NoteTrash(SafTrashFiles(context.contentResolver, note.tree))
}

/** Lo que se está preguntando sobre mandar una nota a la papelera, en una pantalla. */
@Stable
class TrashState(private val context: Context, private val tree: Uri, private val scope: CoroutineScope) {
    var asking by mutableStateOf<Trashing.Asking?>(null)
    private var looking = false

    /** Pregunta por la nota [id], que está en [path]. */
    fun ask(id: String, path: String) {
        if (looking) return
        looking = true
        scope.launch {
            try {
                asking = Trashing.look(context, Trashing.Note(tree, id, path))
            } finally {
                looking = false
            }
        }
    }
}

@Composable
fun rememberTrashState(tree: Uri): TrashState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(tree) { TrashState(context, tree, scope) }
}

/**
 * Las preguntas y los avisos de la papelera en una pantalla con [vault].
 * [onSent] recibe el id de la nota que ya no está, la haya mandado esta pantalla u
 * otra; [onOpen] abre una donde se ve lo que tiene sin guardar.
 */
@Composable
fun TrashDialogs(
    state: TrashState,
    tree: Uri,
    vault: VaultState,
    snackbar: SnackbarHostState,
    onSent: (id: String) -> Unit,
    onOpen: (id: String, start: NoteStart) -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val sent by rememberUpdatedState(onSent)
    LaunchedEffect(tree, vault) {
        Trashing.changes.collect { change ->
            if (change.note.tree != tree) return@collect
            if (change.sent) {
                // El editor que la tuviera abierta, sin nada que guardar.
                Editing.session(change.note.uri)?.takeIf { !it.dirty }?.let(Editing::close)
                vault.forget(change.note.id)
                sent(change.note.id)
            }
            vault.refresh()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tree, snackbar, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            Trashing.notice.collectLatest { notice ->
                if (notice == null || notice.note.tree != tree) return@collectLatest
                val answer = snackbar.showSnackbar(
                    notice.message,
                    actionLabel = notice.trashed?.let { context.getString(if (notice.again) R.string.editor_retry else R.string.undo) },
                    duration = SnackbarDuration.Long,
                )
                if (answer == SnackbarResult.ActionPerformed) Trashing.restore(context, notice)
                Trashing.told(notice)
            }
        }
    }

    val asking = state.asking ?: return
    fun close() {
        state.asking = null
    }
    when (asking) {
        is Trashing.Asking.Off -> EditingOffDialog(
            onSettings = {
                close()
                onSettings()
            },
            onDismiss = ::close,
        )
        is Trashing.Asking.Unsaved -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(stringResource(R.string.trash_unsaved_title)) },
            text = { Text(stringResource(R.string.trash_unsaved, asking.note.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        close()
                        onOpen(asking.note.id, asking.where)
                    },
                ) { Text(stringResource(R.string.append_lost_open)) }
            },
            dismissButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) } },
        )
        is Trashing.Asking.Confirm -> AlertDialog(
            onDismissRequest = ::close,
            title = { Text(stringResource(R.string.trash_confirm_title)) },
            text = { Text(stringResource(R.string.trash_confirm, asking.note.title, NoteTrash.FOLDER)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        close()
                        Trashing.send(context, asking) { state.asking = it }
                    },
                ) { Text(stringResource(R.string.trash_confirm_send)) }
            },
            dismissButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
