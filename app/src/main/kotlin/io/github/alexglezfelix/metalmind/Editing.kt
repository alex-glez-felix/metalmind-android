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
import io.github.alexglezfelix.metalmind.core.NoteAppender
import io.github.alexglezfelix.metalmind.core.NoteDraft
import io.github.alexglezfelix.metalmind.core.NoteEditing
import io.github.alexglezfelix.metalmind.core.NoteLines
import io.github.alexglezfelix.metalmind.core.NoteName
import io.github.alexglezfelix.metalmind.core.NoteWriter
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** El editor de notas enteras, uno por proceso; solo con [VaultSettings.editNotes]. */
object Editing {
    /**
     * Todo lo que escribe en notas o borradores, de a una cosa y en orden:
     * tampoco lo que se agrega al final ([Appending]) corre a la vez.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val disk = Dispatchers.IO.limitedParallelism(1)

    /** Lo que se guarda al salir sigue aunque la pantalla ya no esté. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var instance: NoteEditing? = null
    private var drafts: FileNoteDrafts? = null
    private val unsavedNotes = MutableStateFlow<Set<String>>(emptySet())

    /** Las notas con algo escrito que todavía no está en ellas. */
    val unsaved: StateFlow<Set<String>> = unsavedNotes.asStateFlow()

    /** Se crea con [Appending]: cada uno se entera de lo que recupera el otro. */
    fun get(context: Context): NoteEditing {
        Appending.get(context)
        return instance!!
    }

    internal fun create(context: Context, writer: NoteWriter, appender: NoteAppender) {
        val files = FileNoteDrafts(File(context.applicationContext.filesDir, "borradores")).also { drafts = it }
        instance = NoteEditing(writer, files, appender)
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
     * Lo escrito en [draft] como una nota nueva a su lado, con el mismo nombre y
     * un número; la de antes, si está, queda como esté. Devuelve cómo se llama.
     *
     * @throws IOException si no se pudo; lo escrito sigue donde estaba.
     */
    suspend fun saveApart(context: Context, tree: Uri, draft: NoteDraft): String = withContext(NonCancellable + disk) {
        val path = Appending.path(tree, draft.note)
        val name = path.substringAfterLast('/').removeSuffix(NoteName.EXTENSION)
        val result = access {
            val root = SafNoteFolder(context.contentResolver, tree)
            val folder = path.substringBeforeLast('/', "").let { if (it.isEmpty()) root else root.subfolder(it) }
            Capture.save(folder, draft.text, LocalDateTime.now(), name)
        }
        when (result) {
            is CaptureResult.Saved -> result.name
            is CaptureResult.NameTaken -> throw IOException(context.getString(R.string.error_name_taken, result.stem))
            CaptureResult.Empty -> throw IOException(context.getString(R.string.merge_empty))
        }.also {
            try {
                get(context).discard(draft.note, draft.version)
            } catch (_: IOException) {
                // La nota nueva ya está. La otra sigue anotada, y el borrador con ella.
            }
            refreshUnsaved()
        }
    }

    /** Lo escrito y sin guardar de [note]. */
    suspend fun draft(context: Context, note: String): NoteDraft? = withContext(disk) { get(context).draft(note) }

    /**
     * Olvida lo escrito en [note].
     *
     * @throws IOException si la nota estaba a medias y no se pudo devolver.
     */
    suspend fun forget(context: Context, note: String) = withContext(NonCancellable + disk) {
        try {
            get(context).discard(note)
        } finally {
            refreshUnsaved()
        }
    }

    /**
     * Al cambiar de carpeta, la misma nota tiene otra dirección: lo que quedó
     * sin guardar en ella va a la de [tree], si ahí está ([has], por su id).
     */
    suspend fun bring(context: Context, tree: Uri, has: (String) -> Boolean) {
        val open = sessions.keys.toSet()
        withContext(NonCancellable + disk) {
            val editing = get(context)
            val notes = drafts?.notes().orEmpty() + Appending.writer(context).unresolved().map { it.note } + Appending.unsaved(context)
            for (note in notes - open) {
                val id = Appending.elsewhere(tree, note)?.takeIf(has) ?: continue
                try {
                    editing.move(note, Appending.uri(tree, id))
                } catch (_: IOException) {
                    // Sigue en la de antes.
                }
            }
            refreshUnsaved()
        }
    }

    /** Al abrir la app: completa los guardados que se cortaron. */
    suspend fun recover(context: Context, tree: Uri) = withContext(NonCancellable + disk) {
        get(context).recover { Appending.id(tree, it) != null }
        refreshUnsaved()
    }

    /**
     * Las notas abiertas en el editor, una sesión por nota aunque la enseñen dos
     * pantallas. Una se queda aquí mientras lo escrito no esté en ningún otro
     * lado. Solo en el hilo principal.
     */
    private val sessions = HashMap<String, EditorSession>()

    internal fun session(note: String): EditorSession? = sessions[note]

    internal fun hold(session: EditorSession) {
        sessions[session.note] = session
    }

    /** Cierra el editor que la enseñe, sin guardar: lo suyo ya se resolvió en otro lado. */
    internal fun close(session: EditorSession) {
        session.owner = null
        tell(session.note, null)
        release(session)
    }

    /** Ya no la enseña nadie. Si solo la pantalla tenía lo escrito, se queda. */
    internal fun release(session: EditorSession) {
        if (session.owner == null && !session.onlyHere && sessions[session.note] === session) sessions -= session.note
    }

    /**
     * Lo que pasó al guardar una nota. Se dice en la pantalla que esté a la
     * vista ([EditorNotices]), aunque el editor ya se haya cerrado; [name], si
     * puede ser otra que la que se ve.
     */
    class Notice(val note: String, val result: EditorResult, val name: String?)

    private val pendingNotices = MutableStateFlow<List<Notice>>(emptyList())
    internal val notices: StateFlow<List<Notice>> = pendingNotices.asStateFlow()

    internal fun tell(note: String, result: EditorResult?, name: String? = null) {
        val fine = result == null || result is EditorResult.Saved && result.joined == null
        // De cada nota, lo último: lo que no se pudo guardar antes ya no importa. Una mezcla todavía se puede separar.
        pendingNotices.update { all ->
            val left = all.filterNot { it.note == note && it.result !is EditorResult.Saved }
            if (result == null || fine) left else left + Notice(note, result, name)
        }
    }

    internal fun told(notice: Notice) = pendingNotices.update { it - notice }

    /** Una nota que hay que volver a abrir en el editor; con [resolve], para ver en qué choca. */
    class Wanted(val note: String, val resolve: Boolean)

    internal val wanted = MutableStateFlow<Wanted?>(null)

    /** La nota que, ya abierta, tiene que enseñar en qué choca. */
    internal val resolving = MutableStateFlow<String?>(null)

    /** Deshace una mezcla, con su editor abierto o ya cerrado; lo escrito queda de borrador. */
    internal suspend fun separate(context: Context, joined: Joined): Boolean =
        sessions[joined.draft.note]?.undo(joined) ?: withContext(NonCancellable + disk) {
            get(context).undo(joined).also { refreshUnsaved() }
        }
}

/** Una nota abierta en el editor. */
@Stable
class EditorSession(private val editing: NoteEditing, draft: NoteDraft, unsaved: Boolean) {
    val note = draft.note
    val field = EditorState(draft.text, draft.cursor)

    /** Qué pantalla la enseña: si la abre otra, la anterior deja de escribir en ella. */
    var owner by mutableStateOf<Any?>(null)

    /** Si hay algo que guardar. */
    var dirty by mutableStateOf(unsaved)
        private set
    var saving by mutableStateOf(false)
        private set

    /** De qué parte lo escrito: la nota de entonces y el último borrador que se leyó o se guardó. */
    private class From(val base: ByteArray, val ask: Boolean, val version: Long) {
        val text = NoteLines.of(base)?.text.orEmpty()

        constructor(draft: NoteDraft) : this(draft.base, draft.ask, draft.version)
    }

    private var from = From(draft)

    /** Lo último que se sabe que está en la nota o en un borrador. */
    private var safe = draft.text

    /**
     * De a una: cada cosa toma lo escrito cuando le toca, y termina de leer lo
     * que quedó antes de la siguiente. Todo lo de aquí cambia en el hilo principal.
     */
    private val oneAtATime = Mutex()

    /** Si lo escrito no está en ningún otro lado: cerrar lo perdería. */
    val onlyHere: Boolean get() = dirty && this.field.text != safe

    fun edited() {
        dirty = true
    }

    private fun draft(text: String) = NoteDraft(note, from.base, text, field.cursor, from.ask, from.version)

    /** Si [text] es lo que dice la nota: no hay nada que dejar en borrador. */
    private fun unchanged(text: String) = text == from.text && !from.ask

    /** Deja lo escrito en la app. */
    fun keep() {
        if (dirty) Editing.scope.launch { oneAtATime.withLock { keepNow() } }
    }

    private suspend fun keepNow() {
        if (!dirty) return
        val text = field.text
        if (unchanged(text)) safe = text
        // Ya está en la nota o en el borrador.
        if (text == safe) return
        val draft = draft(text)
        val left = withContext(NonCancellable + Editing.disk) {
            try {
                editing.keep(draft)
            } catch (_: IOException) {
                null
            } finally {
                Editing.refreshUnsaved()
            }
        }
        if (left != null) read(left, text)
    }

    /**
     * El borrador que quedó de guardar [text]. Si otra pantalla había escrito,
     * trae también lo suyo, y solo cuenta como leído si llega al campo; si aquí
     * se siguió escribiendo, se junta la próxima vez.
     */
    private fun read(left: NoteDraft, text: String) {
        if (left.text != text) {
            if (field.text != text) return
            field.replaceAll(left.text)
        }
        safe = left.text
        from = From(left)
    }

    /** Guarda lo escrito en la nota; `null` si no había nada que guardar. */
    suspend fun save(answers: Rewrite.Answers? = null): EditorResult? = oneAtATime.withLock {
        if (!dirty) return null
        val text = field.text
        val draft = draft(text)
        // Con todo deshecho a mano, solo hay que olvidar el borrador.
        val nothing = unchanged(text)
        saving = true
        var left: NoteDraft? = null
        val result = withContext(NonCancellable + Editing.disk) {
            try {
                if (nothing) {
                    editing.discard(note, draft.version)
                    return@withContext null
                }
                val result = editing.save(draft, answers)
                // Un borrador de antes no es lo que está en la pantalla: solo vale el que dejó este guardado.
                val kept = when (result) {
                    is EditorResult.NotSaved -> result.kept
                    is EditorResult.Conflict -> result.kept
                    is EditorResult.Saved -> false
                    EditorResult.Gone, is EditorResult.NotEditable -> true
                }
                if (kept) left = editing.draft(note)
                result
            } catch (e: IOException) {
                EditorResult.NotSaved(e.message, kept = false)
            } finally {
                Editing.refreshUnsaved()
            }
        }
        saving = false
        left?.let { read(it, text) }
        val more = field.text.let { it != text && it != left?.text }
        if (result is EditorResult.Saved && !more) {
            // Con lo que llegó de otro equipo, si algo llegó.
            from = From(result.note, ask = false, version = NoteDraft.newVersion())
            if (from.text != text) field.replaceAll(from.text)
            safe = from.text
        } else if (result is EditorResult.Saved) {
            from = From(draft.after(text))
            safe = text
        }
        if (more) {
            // Se escribió más mientras se guardaba.
            keepNow()
        } else if (result == null || result is EditorResult.Saved) {
            dirty = false
        }
        result
    }

    /** Deshace una mezcla, sin perder lo que se escribió después; `false` si la nota ya es otra. */
    suspend fun undo(joined: Joined): Boolean = oneAtATime.withLock {
        val text = field.text
        val from = from
        var left: NoteDraft? = null
        val done = withContext(NonCancellable + Editing.disk) {
            editing.undo(joined, text, from.base, from.version).also { done ->
                if (done) left = editing.draft(note)
                Editing.refreshUnsaved()
            }
        }
        left?.let {
            dirty = true
            read(it, text)
            // Lo que se alcanzó a escribir mientras tanto se le suma.
            if (field.text != safe) keepNow()
        }
        done
    }

    /** Lo de aquí, a una nota aparte. Devuelve cómo se llama. */
    suspend fun saveApart(context: Context, tree: Uri): String = oneAtATime.withLock {
        Editing.saveApart(context, tree, draft(field.text)).also { dirty = false }
    }

    /**
     * Olvida lo escrito.
     *
     * @throws IOException si la nota estaba a medias y no se pudo devolver; no se olvida nada.
     */
    suspend fun discard() = oneAtATime.withLock {
        val version = from.version
        withContext(NonCancellable + Editing.disk) {
            try {
                editing.discard(note, version)
            } finally {
                Editing.refreshUnsaved()
            }
        }
        dirty = false
    }
}
