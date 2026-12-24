package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alexglezfelix.metalmind.core.Capture
import io.github.alexglezfelix.metalmind.core.CaptureResult
import io.github.alexglezfelix.metalmind.core.EditorResult
import io.github.alexglezfelix.metalmind.core.FileNoteDrafts
import io.github.alexglezfelix.metalmind.core.Joined
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteLines
import io.github.alexglezfelix.metalmind.core.NoteName
import io.github.alexglezfelix.metalmind.core.Rewrite
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** El editor de notas enteras, uno por proceso; solo con [VaultSettings.editNotes]. */
object Editing {
    /** De a una cosa por vez y en orden: un borrador viejo nunca pisa uno nuevo. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val disk = Dispatchers.IO.limitedParallelism(1)

    /** Lo que se guarda al salir sigue aunque la pantalla ya no esté. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var instance: NoteEditing? = null
    private var drafts: FileNoteDrafts? = null
    private val unsavedNotes = MutableStateFlow<Set<String>>(emptySet())

    /** Las notas con algo escrito que todavía no está en ellas. */
    val unsaved: StateFlow<Set<String>> = unsavedNotes.asStateFlow()

    @Synchronized
    fun get(context: Context): NoteEditing = instance ?: run {
        val app = context.applicationContext
        val files = FileNoteDrafts(File(app.filesDir, "borradores")).also { drafts = it }
        NoteEditing(Appending.writer(app), files, Appending.get(app)).also { instance = it }
    }

    /** Vuelve a mirar qué notas tienen borrador. */
    internal suspend fun lookAgain(context: Context) = withContext(disk) {
        get(context)
        refreshUnsaved()
    }

    internal fun refreshUnsaved() {
        unsavedNotes.value = drafts?.notes().orEmpty()
    }

    /**
     * Lo escrito en [note] como una nota nueva a su lado, con el mismo nombre y
     * un número; la de antes, si está, queda como esté. Devuelve cómo se llama.
     */
    suspend fun saveApart(context: Context, tree: Uri, note: String, text: String): String = withContext(NonCancellable + disk) {
        val path = Appending.path(tree, note)
        val root = SafNoteFolder(context.contentResolver, tree)
        val folder = path.substringBeforeLast('/', "").let { if (it.isEmpty()) root else root.subfolder(it) }
        val name = path.substringAfterLast('/').removeSuffix(NoteName.EXTENSION)
        when (val result = Capture.save(folder, text, LocalDateTime.now(), name)) {
            is CaptureResult.Saved -> result.name
            is CaptureResult.NameTaken -> throw IOException(context.getString(R.string.error_name_taken, result.stem))
            CaptureResult.Empty -> throw IOException(context.getString(R.string.merge_empty))
        }.also {
            get(context).discard(note)
            refreshUnsaved()
        }
    }

    /** Lo escrito y sin guardar de [note]. */
    suspend fun draft(context: Context, note: String): NoteDraft? = withContext(disk) { get(context).draft(note) }

    /** Olvida lo escrito en [note]. */
    suspend fun forget(context: Context, note: String) = withContext(NonCancellable + disk) {
        get(context).discard(note)
        refreshUnsaved()
    }

    /** Al abrir la app: completa los guardados que se cortaron. */
    suspend fun recover(context: Context, tree: Uri) = withContext(NonCancellable + disk) {
        get(context).recover { Appending.id(tree, it) != null }
        refreshUnsaved()
    }
}

/** Una nota abierta en el editor. */
@Stable
class EditorSession(private val editing: NoteEditing, draft: NoteDraft, unsaved: Boolean) {
    val note = draft.note
    val field = EditorState(draft.text, draft.cursor)

    /** Si hay algo que guardar. */
    var dirty by mutableStateOf(unsaved)
        private set
    var saving by mutableStateOf(false)
        private set

    // De esto parte lo escrito. Solo cambia en [Editing.disk], y ahí se lee.
    @Volatile
    private var base = draft.base

    @Volatile
    private var baseText = NoteLines.of(draft.base)?.text.orEmpty()

    @Volatile
    private var ask = draft.ask
    private val oneSave = Mutex()

    fun edited() {
        dirty = true
    }

    /** Deja lo escrito en la app. */
    fun keep() {
        if (!dirty) return
        val text = field.text
        val cursor = field.cursor
        Editing.scope.launch(Editing.disk) {
            // Se guardó entretanto.
            if (text == baseText) return@launch
            try {
                editing.keep(NoteDraft(note, base, text, cursor, ask))
            } catch (_: IOException) {
                // Sin espacio: lo escrito sigue en el campo, y guardar dirá qué pasa.
            }
            Editing.refreshUnsaved()
        }
    }

    /** Guarda lo escrito en la nota; `null` si no había nada que guardar. */
    suspend fun save(answers: Rewrite.Answers? = null): EditorResult? = oneSave.withLock {
        val text = field.text
        val cursor = field.cursor
        if (!dirty) return null
        saving = true
        val result = withContext(NonCancellable + Editing.disk) {
            if (text == baseText && !ask) {
                // Se deshizo todo a mano.
                editing.discard(note)
                Editing.refreshUnsaved()
                return@withContext null
            }
            val draft = NoteDraft(note, base, text, cursor, ask)
            editing.save(draft, answers).also { result ->
                if (result is EditorResult.Saved) {
                    base = draft.after(text).base
                    baseText = text
                    ask = false
                }
                Editing.refreshUnsaved()
            }
        }
        saving = false
        if (field.text == text) {
            if (result is EditorResult.Saved) {
                val now = NoteLines.of(result.note)?.text
                if (now != null) {
                    // Con lo que llegó de otro equipo, si algo llegó.
                    if (now != text) field.replaceAll(now)
                    withContext(NonCancellable + Editing.disk) {
                        base = result.note
                        baseText = now
                    }
                }
            }
            if (result == null || result is EditorResult.Saved) dirty = false
        } else {
            // Se escribió más mientras se guardaba.
            keep()
        }
        result
    }

    /** Deshace una mezcla; `false` si la nota ya es otra. */
    suspend fun undo(joined: Joined): Boolean = oneSave.withLock {
        val done = withContext(NonCancellable + Editing.disk) {
            editing.undo(joined).also {
                if (it) {
                    base = joined.draft.base
                    baseText = NoteLines.of(base)?.text.orEmpty()
                    ask = true
                }
                Editing.refreshUnsaved()
            }
        }
        if (done) {
            field.replaceAll(joined.draft.text)
            dirty = true
        }
        done
    }

    /** Lo de aquí, a una nota aparte. Devuelve cómo se llama. */
    suspend fun saveApart(context: Context, tree: Uri): String = oneSave.withLock {
        Editing.saveApart(context, tree, note, field.text).also { dirty = false }
    }

    /** Olvida lo escrito. */
    suspend fun discard() = oneSave.withLock {
        dirty = false
        withContext(NonCancellable + Editing.disk) {
            editing.discard(note)
            Editing.refreshUnsaved()
        }
    }
}
