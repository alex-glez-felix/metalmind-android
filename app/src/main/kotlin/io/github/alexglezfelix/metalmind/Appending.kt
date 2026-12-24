package io.github.alexglezfelix.metalmind

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.AppendDrafts
import io.github.alexglezfelix.metalmind.core.AppendResult
import io.github.alexglezfelix.metalmind.core.EditResult
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.IndexedNote
import io.github.alexglezfelix.metalmind.core.Interrupted
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteWriter
import io.github.alexglezfelix.metalmind.core.VaultIndex
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Agregar al final de las notas; solo con [VaultSettings.editNotes]. Uno por proceso. */
object Appending {
    private var instance: NoteAppender? = null
    private var writer: NoteWriter? = null

    @Synchronized
    fun get(context: Context): NoteAppender = instance ?: run {
        NoteAppender(writer(context), drafts(context)).also { instance = it }
    }

    /** El único que escribe en notas que ya existen: también lo usa el editor ([Editing]). */
    @Synchronized
    fun writer(context: Context): NoteWriter = writer ?: run {
        val app = context.applicationContext
        // En los archivos de la app y no en su caché: el sistema la vacía cuando quiere.
        NoteWriter(SafNoteFiles(app.contentResolver), FileEditJournal(File(app.filesDir, "ediciones"))).also { writer = it }
    }

    fun drafts(context: Context): AppendDrafts = Drafts(context.applicationContext)

    fun uri(tree: Uri, id: String): String = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()

    /** El id de una nota de [tree], o `null` si [note] es de otra carpeta. */
    fun id(tree: Uri, note: String): String? {
        val uri = Uri.parse(note)
        val same = uri.authority == tree.authority &&
            DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(tree)
        return if (same) DocumentsContract.getDocumentId(uri) else null
    }

    /** Dónde está [note] dentro de [tree], también si ya se borró. Solo sirve con ids que son rutas, como los del teléfono; si no, queda en la raíz. */
    fun path(tree: Uri, note: String): String {
        val id = DocumentsContract.getDocumentId(Uri.parse(note))
        val root = DocumentsContract.getTreeDocumentId(tree)
        return if (id.startsWith(root)) id.removePrefix(root).trimStart('/') else id.substringAfterLast('/').substringAfterLast(':')
    }

    private class Drafts(context: Context) : AppendDrafts {
        private val prefs = context.getSharedPreferences("agregar", Context.MODE_PRIVATE)

        override fun load(note: String): String = prefs.getString(note, null).orEmpty()

        // `commit` a propósito: con la nota ya escrita, que en disco no siga diciendo que falta.
        @SuppressLint("ApplySharedPref")
        override fun save(note: String, text: String) {
            if (text == load(note)) return
            val change = prefs.edit().putString(note, text.ifEmpty { null })
            if (text.isEmpty()) change.commit() else change.apply()
        }
    }
}

/** Lo que se está escribiendo para agregar a una nota. */
@Stable
class AppendState(val note: String, private val drafts: AppendDrafts) {
    var field by mutableStateOf(drafts.load(note).let { TextFieldValue(it, TextRange(it.length)) })

    /** Con algo a medias, abierto desde el principio: que se vea que falta guardarlo. */
    var open by mutableStateOf(field.text.isNotBlank())

    /** Si se abrió con el botón: a escribir enseguida. */
    var asked by mutableStateOf(false)
    var saving by mutableStateOf(false)

    fun keep() {
        // Mientras se guarda, el borrador es de quien guarda.
        if (!saving) drafts.save(note, if (field.text.isBlank()) "" else field.text)
    }

    /** Lo que diga el borrador: al fallar puede tener también algo de antes. */
    fun reload() {
        val text = drafts.load(note)
        if (text != field.text) field = TextFieldValue(text, TextRange(text.length))
    }
}

/** La URI de [note] para escribir en ella; `null` si no se permite modificar notas o no hay ninguna. */
@Composable
fun rememberEditableUri(note: IndexedNote?): String? {
    val context = LocalContext.current
    fun allowedFolder() = VaultSettings(context).run { if (editNotes) folder else null }
    var tree by remember { mutableStateOf(allowedFolder()) }
    // En Ajustes, que puede ser otra pantalla, se enciende y se apaga.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tree = allowedFolder() }
    return note?.let { tree?.let { folder -> Appending.uri(folder, it.id) } }
}

/** Lo que se está agregando a la nota [uri]; `null` sin ella. */
@OptIn(FlowPreview::class)
@Composable
fun rememberAppendState(uri: String?): AppendState? {
    val context = LocalContext.current
    if (uri == null) return null
    val state = remember(uri) { AppendState(uri, Appending.drafts(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { state.keep() }
    LaunchedEffect(state) { snapshotFlow { state.field.text }.debounce(DRAFT_MS).collect { state.keep() } }
    DisposableEffect(state) { onDispose { state.keep() } }
    return state
}

/**
 * El campo al pie de la nota: lo escrito va al final, tal cual. Atrás lo cierra
 * y lo escrito queda de borrador en esa nota. [onDone] dice cómo salió: al
 * guardar, este campo ya no está para mostrarlo.
 */
@Composable
fun AppendBar(state: AppendState, noteText: String, index: VaultIndex, onDone: (message: String, saved: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.asked) {
        if (!state.asked) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
        state.asked = false
    }
    BackHandler {
        state.keep()
        state.open = false
    }
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(noteText) { inside = withContext(Dispatchers.Default) { NoteAppender.endsInside(noteText) } }

    val saved = stringResource(R.string.append_saved)
    val failed = stringResource(R.string.append_failed)
    val failedBecause = stringResource(R.string.append_failed_because)
    val check = stringResource(R.string.append_check)
    val gone = stringResource(R.string.append_gone)
    val tooBig = stringResource(R.string.append_too_big)
    val notText = stringResource(R.string.append_not_text)

    fun save() {
        val text = state.field.text
        if (state.saving || text.isBlank()) return
        state.saving = true
        scope.launch {
            // Aunque se salga de la nota, lo empezado termina.
            val result = withContext(NonCancellable + Dispatchers.IO) { Appending.get(context).append(state.note, text) }
            if (result == AppendResult.Saved) {
                // Lo escrito mientras se guardaba sigue ahí, sin lo que ya está en la nota.
                val rest = if (state.field.text.startsWith(text)) state.field.text.substring(text.length).trimStart('\n') else state.field.text
                state.field = TextFieldValue(rest, TextRange(rest.length))
                state.open = rest.isNotBlank()
            } else if (state.field.text == text) {
                state.reload()
            }
            state.saving = false
            state.keep()
            val message = when (result) {
                AppendResult.Saved -> saved
                is AppendResult.NotSaved -> result.cause?.let { failedBecause.format(it) } ?: failed
                AppendResult.Check -> check
                AppendResult.Gone -> gone
                is AppendResult.NotEditable -> if (result.reason == EditResult.Reason.TooBig) tooBig else notText
            }
            onDone(message, result == AppendResult.Saved)
        }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.imePadding()) {
            if (inside) {
                Text(
                    stringResource(R.string.append_inside),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
            }
            TextField(
                value = state.field,
                // Al cerrarse, el teclado entrega otra vez lo que estaba componiendo:
                // ya guardado, volvería como borrador.
                onValueChange = { if (state.open) state.field = continueList(state.field, it) },
                placeholder = { Text(stringResource(R.string.append_placeholder)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    // Que se siga viendo el final de la nota.
                    .heightIn(max = 200.dp)
                    .focusRequester(focus)
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || !it.isCtrlPressed) return@onPreviewKeyEvent false
                        val format = Format.forShortcut(it)
                        when {
                            format != null -> state.field = format.apply(state.field)
                            it.key == Key.Enter -> save()
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            )
            CaptureToolbar(
                suggestions = rememberCompletions(state.field, index) { state.field = it },
                onFormat = { state.field = it.apply(state.field) },
                onSave = if (state.field.text.isNotBlank()) ({ save() }) else null,
            )
        }
    }
}

/**
 * Lo que se estaba agregando cuando la app se cerró. Lo que quedó a medias se
 * completa sin preguntar; de lo que no quedó, se pregunta qué hacer. Con el
 * ajuste apagado no se toca nada: espera a que se encienda.
 */
@Composable
fun InterruptedAppends(tree: Uri, allowed: Boolean, onChanged: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var left by remember(tree) { mutableStateOf(emptyList<Interrupted>()) }
    LaunchedEffect(tree, allowed) {
        if (allowed) Editing.recover(context, tree) else Editing.lookAgain(context)
        left = if (!allowed) emptyList() else withContext(Dispatchers.IO) { Appending.get(context).interrupted { Appending.id(tree, it) != null } }
        if (allowed) onChanged()
    }
    val lost = left.firstOrNull() ?: return
    fun done(then: () -> Unit = {}, action: NoteAppender.() -> Unit) {
        scope.launch {
            withContext(NonCancellable + Dispatchers.IO) { Appending.get(context).action() }
            left = left - lost
            then()
        }
    }
    val clipboard = LocalClipboardManager.current
    val name = Appending.path(tree, lost.note).substringAfterLast('/').removeSuffix(".md")
    AlertDialog(
        // Solo con un botón: que no se pierda por un toque afuera.
        onDismissRequest = {},
        title = { Text(stringResource(R.string.append_lost_title)) },
        text = {
            Column {
                Text(
                    stringResource(
                        when (lost.state) {
                            Interrupted.State.NotApplied -> R.string.append_lost
                            Interrupted.State.Changed -> R.string.append_lost_changed
                            Interrupted.State.Gone -> R.string.append_lost_gone
                        },
                        name,
                    ),
                )
                SelectionContainer(Modifier.padding(top = 12.dp).heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    Text(lost.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            if (lost.state == Interrupted.State.Gone) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(lost.text)) }) { Text(stringResource(R.string.copy)) }
            } else {
                TextButton(onClick = { done(then = { Appending.id(tree, lost.note)?.let(onOpen) }) { release(lost) } }) {
                    Text(stringResource(R.string.append_lost_open))
                }
            }
        },
        dismissButton = { TextButton(onClick = { done { forget(lost) } }) { Text(stringResource(R.string.append_lost_forget)) } },
    )
}

/**
 * Lleva la lista al final de su elemento [item], aunque sea más alto que la
 * pantalla, y lo sigue mientras el teclado termina de subir o bajar.
 */
suspend fun LazyListState.showEnd(item: Int) {
    withTimeoutOrNull(KEYBOARD_MS) {
        snapshotFlow { layoutInfo.viewportSize }.collect {
            scrollToItem(item)
            val shown = layoutInfo.visibleItemsInfo.firstOrNull { it.index == item } ?: return@collect
            val hidden = shown.offset + shown.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
            if (hidden > 0) scrollBy(hidden.toFloat())
        }
    }
}

private const val DRAFT_MS = 500L
private const val KEYBOARD_MS = 800L
