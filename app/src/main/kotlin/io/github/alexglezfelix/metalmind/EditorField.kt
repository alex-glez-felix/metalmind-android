package io.github.alexglezfelix.metalmind

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.EditText
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import io.github.alexglezfelix.metalmind.core.LocalEdit
import io.github.alexglezfelix.metalmind.core.EditHistory
import io.github.alexglezfelix.metalmind.core.LinkSuggestion
import io.github.alexglezfelix.metalmind.core.LocalEdits
import io.github.alexglezfelix.metalmind.core.TagSuggestion
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * El campo donde se edita una nota entera, y el de la captura. Es un
 * `EditText` y no un campo de Compose, que con un texto largo tarda más de un
 * segundo por tecla (docs/edicion.md §8).
 *
 * Compose solo se entera de lo poco que cambia fuera del campo ([query],
 * [changes], [blank]): así una tecla no vuelve a armar la pantalla.
 */
@Stable
class EditorState(text: String, cursor: Int) {
    /** El `#tag` o el `[[link]]` donde está el cursor. */
    var query by mutableStateOf<LocalEdits.Query?>(null)
        private set

    /** Sube con cada cambio del texto. */
    var changes by mutableIntStateOf(0)
        private set

    /** Sube también con los que no escribió la persona. */
    var revision by mutableIntStateOf(0)
        private set
    var empty by mutableStateOf(text.isEmpty())
        private set
    var blank by mutableStateOf(text.isBlank())
        private set

    /** Lo que se puede deshacer dura mientras la nota siga abierta. */
    internal val history = EditHistory()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    private var view: EditText? = null
    private var kept = text
    private var keptCursor = cursor

    /** Una copia de lo escrito. */
    val text: String get() = view?.text?.toString() ?: kept
    val cursor: Int get() = view?.selectionEnd ?: keptCursor

    /** Si dice justo [other], sin copiar lo escrito. */
    fun says(other: String): Boolean = (view?.text ?: kept).let { it.length == other.length && it.contentEquals(other) }

    /** En qué renglón está el cursor, desde cero. */
    val cursorLine: Int get() = text.let { all -> (0 until cursor.coerceAtMost(all.length)).count { all[it] == '\n' } }

    fun undo() = replay(history.undo())

    fun redo() = replay(history.redo())

    private fun replay(edits: List<LocalEdit>) {
        val field = view ?: return
        replaying = true
        for (change in edits) field.apply(change)
        replaying = false
        historyChanged()
    }

    internal fun historyChanged() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    fun format(format: Format) = edit { field -> LocalEdits.format(field.text, field.selectionStart, field.selectionEnd, format::apply) }

    /** Pone lo elegido en vez de lo que se estaba escribiendo. */
    fun accept(name: String) = edit { query?.accept(name) }

    /** Escribe [text] en vez de lo seleccionado, con el cursor detrás. */
    fun insert(text: String) = insert { _, _, _ -> text to text.length }

    /**
     * Lo mismo con lo que diga [make] según lo que hay y la selección, y el
     * cursor donde diga. Se puede deshacer. También sin campo: una nota abierta
     * al lado lo quita.
     */
    fun insert(make: (CharSequence, Int, Int) -> Pair<String, Int>) {
        val field = view
        if (field == null) {
            val at = keptCursor.coerceIn(0, kept.length)
            val (text, cursor) = make(kept, at, at)
            kept = kept.replaceRange(at, at, text)
            keptCursor = at + cursor
            looked(kept)
            return
        }
        // Al revés cuando se seleccionó hacia atrás.
        val start = minOf(field.selectionStart, field.selectionEnd)
        val end = maxOf(field.selectionStart, field.selectionEnd)
        val (text, cursor) = make(field.text, start, end)
        inserting = true
        field.apply(LocalEdit(start, end, text, start + cursor, start + cursor))
        inserting = false
    }

    /** Otro texto, con el cursor en [cursor]: lo que se estaba escribiendo ya no está. */
    fun show(text: String, cursor: Int = text.length) {
        replaceAll(text)
        val at = cursor.coerceIn(0, text.length)
        val field = view
        if (field == null) {
            keptCursor = at
            return
        }
        field.setSelection(at)
        // Que el teclado olvide la palabra a medias: al seguir, la escribiría otra vez.
        field.context.getSystemService(InputMethodManager::class.java).restartInput(field)
    }

    /** Cambia el texto por [text], tocando solo lo que es distinto: el cursor sigue donde estaba. */
    fun replaceAll(text: String) {
        // Deshacer a través de lo que llegó de fuera lo quitaría, y las posiciones ya son otras. También sin
        // campo: la pantalla de los choques lo quita, y la historia lo espera.
        history.clear()
        historyChanged()
        val field = view
        if (field == null) {
            kept = text
            keptCursor = keptCursor.coerceIn(0, text.length)
            looked(text)
            return
        }
        val old = field.text
        val shorter = minOf(old.length, text.length)
        var head = 0
        while (head < shorter && old[head] == text[head]) head++
        var tail = 0
        while (tail < shorter - head && old[old.length - 1 - tail] == text[text.length - 1 - tail]) tail++
        BaseInputConnection.removeComposingSpans(old)
        silent = true
        old.replace(head, old.length - tail, text, head, text.length - tail)
        silent = false
        looked(field.text)
        selectionChanged(field)
    }

    /** A escribir: el foco y el teclado. */
    fun focus() {
        val field = view ?: return
        field.requestFocus()
        // Hasta que la ventana lo sabe, el teclado no sale.
        field.post { field.context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    /** Si está en alguna pantalla. */
    internal val shown get() = view != null

    /** Un cambio que no escribió la persona. */
    internal var silent = false

    /** Algo que no salió del teclado: un salto no es un Enter. */
    internal var inserting = false

    /** Deshaciendo o rehaciendo: ya está en la historia. */
    internal var replaying = false

    private fun edit(change: (EditText) -> LocalEdit?) {
        val field = view ?: return
        change(field)?.let { field.apply(it) }
    }

    internal fun attach(field: EditText) {
        // La misma nota puede estar en otra pantalla, que no se ha enterado: vale lo que diga su campo.
        view?.let(::detach)
        field.setText(kept)
        field.setSelection(keptCursor.coerceIn(0, field.length()))
        view = field
        kept = ""
        // El renglón del cursor arriba, por donde se leía; al final de la nota, hasta donde dé.
        field.doOnLayout {
            val layout = field.layout ?: return@doOnLayout
            val room = layout.height - (field.height - field.compoundPaddingTop - field.compoundPaddingBottom)
            field.scrollTo(0, layout.getLineTop(layout.getLineForOffset(field.selectionEnd)).coerceIn(0, maxOf(0, room)))
        }
    }

    /** Si [field] es el que se está usando, y no uno que otra pantalla no ha quitado. */
    internal fun uses(field: EditText) = view === field

    internal fun detach(field: EditText) {
        if (!uses(field)) return
        kept = text
        keptCursor = cursor
        view = null
    }

    internal fun textChanged(text: CharSequence) {
        changes++
        looked(text)
    }

    private fun looked(text: CharSequence) {
        revision++
        empty = text.isEmpty()
        blank = text.isBlank()
    }

    internal fun selectionChanged(field: EditText) {
        query = if (field.selectionStart == field.selectionEnd) LocalEdits.query(field.text, field.selectionEnd) else null
    }

    internal companion object {
        fun EditText.apply(change: LocalEdit) {
            // Lo que el teclado tuviera a medias ya no está donde cree.
            BaseInputConnection.removeComposingSpans(text)
            beginBatchEdit()
            text.replace(change.start, change.end, change.text)
            setSelection(change.selectionStart, change.selectionEnd)
            endBatchEdit()
        }
    }
}

/** Las sugerencias para lo que se escribe. Se buscan fuera del hilo principal: las de antes siguen hasta que llegan. */
@Composable
fun rememberSuggestions(editor: EditorState, index: VaultIndex): (@Composable () -> Unit)? {
    var tags by remember { mutableStateOf(emptyList<TagSuggestion>()) }
    var links by remember { mutableStateOf(emptyList<LinkSuggestion>()) }
    LaunchedEffect(editor, index) {
        snapshotFlow { editor.query }.collectLatest { query ->
            when (query) {
                null -> {
                    tags = emptyList()
                    links = emptyList()
                }
                is LocalEdits.Query.Tag -> {
                    tags = withContext(Dispatchers.Default) { index.suggestions(query.prefix) }
                    links = emptyList()
                }
                is LocalEdits.Query.Link -> {
                    links = withContext(Dispatchers.Default) { index.linkSuggestions(query.prefix) }
                    tags = emptyList()
                }
            }
        }
    }
    return when {
        links.isNotEmpty() -> ({ LinkSuggestions(links) { editor.accept(it.target) } })
        tags.isNotEmpty() -> ({ TagSuggestions(tags) { editor.accept(it.name) } })
        else -> null
    }
}

/** [onShortcut] ve antes las teclas con Ctrl y Esc; las que no usa siguen su camino. */
@Composable
fun EditorField(
    state: EditorState,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    reading: Reading = LocalReading.current,
    placeholder: String = "",
    onShortcut: (KeyEvent) -> Boolean = { false },
) {
    val look = LocalLook.current
    val accent = MaterialTheme.colorScheme.primary
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val style = reading.of(MaterialTheme.typography.bodyLarge)
    AndroidView(
        factory = { NoteEditText(it, state) },
        update = { field ->
            field.onSave = onSave
            field.onShortcut = onShortcut
            if (field.hint?.toString().orEmpty() != placeholder) field.hint = placeholder
            field.setTextColor(look.note.text.toArgb())
            field.highlightColor = accent.copy(alpha = 0.3f).toArgb()
            field.setHintTextColor(faint.toArgb())
            field.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.fontSize.value)
            field.setLineSpacing(0f, 1.2f)
            field.tintHandles(accent.toArgb())
            val side = (reading.padding.value * field.resources.displayMetrics.density).toInt()
            if (field.paddingLeft != side) field.setPadding(side, side / 2, side, side / 2)
        },
        onRelease = { state.detach(it) },
        modifier = modifier,
    )
}

@SuppressLint("AppCompatCustomView", "ViewConstructor")
internal class NoteEditText(context: Context, private val state: EditorState) : EditText(context) {
    var onSave: () -> Unit = {}
    var onShortcut: (KeyEvent) -> Boolean = { false }

    /** `super` llama a [onSelectionChanged] antes de que esto exista. */
    private val ready = true

    init {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        gravity = Gravity.TOP
        background = ColorDrawable(0)
        isVerticalScrollBarEnabled = true
        // El texto no va en el estado de la pantalla: con una nota larga, Android cierra la app.
        isSaveEnabled = false
        freezesText = false
        // Un tamaño fijo, que Compose cambia por el que hay: con «ajustarse al
        // contenido», cada tecla vuelve a medir la nota y la pantalla.
        layoutParams = ViewGroup.LayoutParams(0, 0)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
        state.attach(this)
        addTextChangedListener(Enter())
    }

    fun tintHandles(color: Int) {
        val cursor = GradientDrawable().apply {
            setColor(color)
            setSize((2 * resources.displayMetrics.density).toInt(), 0)
        }
        textCursorDrawable = cursor
        for (handle in listOf(textSelectHandle, textSelectHandleLeft, textSelectHandleRight)) handle?.mutate()?.setTint(color)
    }

    override fun onDetachedFromWindow() {
        // Sin el campo, el teclado se quedaría tapando lo que sigue. Después de esto ya no hay ventana a la que pedírselo.
        // Con la nota en otra pantalla, el teclado es de aquella.
        if (state.uses(this) || !state.shown) context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        super.onDetachedFromWindow()
    }

    /** Dónde empieza la palabra que el teclado tenía a medias al mandar el cambio que se está aplicando; -1 si ninguna. */
    private var composingAt = -1

    /**
     * Con Enter, el teclado en pantalla confirma la palabra y manda el salto de
     * una vez, y Android le quita la marca de «a medias» antes de avisar del
     * cambio ([Enter]): hay que mirarla aquí.
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(connection, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int) = committing { super.commitText(text, newCursorPosition) }

            @RequiresApi(Build.VERSION_CODES.TIRAMISU)
            override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?) =
                committing { super.commitText(text, newCursorPosition, textAttribute) }

            private fun committing(commit: () -> Boolean): Boolean {
                composingAt = BaseInputConnection.getComposingSpanStart(getText())
                try {
                    return commit()
                } finally {
                    composingAt = -1
                }
            }
        }
    }

    /** Las flechas no sacan del campo: en el último renglón, abajo pasaría el foco a la barra. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        super.onKeyDown(keyCode, event) || keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT

    /** Antes que el campo: Esc sin usar es Atrás para Android. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val asks = event.action == KeyEvent.ACTION_DOWN && (event.isCtrlPressed || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
        return asks && onShortcut(event) || super.dispatchKeyEvent(event)
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        @Suppress("SENSELESS_COMPARISON")
        if (ready && state != null && state.uses(this)) state.selectionChanged(this)
    }

    /** El menú del texto y los atajos: con la historia de la app, que sabe de listas y de mezclas. */
    override fun onTextContextMenuItem(id: Int): Boolean = when (id) {
        android.R.id.undo -> true.also { state.undo() }
        android.R.id.redo -> true.also { state.redo() }
        else -> super.onTextContextMenuItem(id)
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_Z && event.isCtrlPressed) {
            if (event.isShiftPressed) state.redo() else state.undo()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_Y && event.isCtrlPressed) {
            state.redo()
            return true
        }
        val format = Format.forShortcut(androidx.compose.ui.input.key.KeyEvent(event))
        return when {
            format != null -> true.also { state.format(format) }
            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_S -> true.also { onSave() }
            else -> super.onKeyShortcut(keyCode, event)
        }
    }

    /** Sigue la lista cuando lo que se escribió es solo un salto de línea, y avisa de cada cambio. */
    private inner class Enter : TextWatcher {
        private var composing = -1
        private var removed = ""
        private var broke = -1
        private var continuing = false

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            composing = if (composingAt >= 0) composingAt else BaseInputConnection.getComposingSpanStart(text)
            removed = if (state.silent || state.replaying) "" else s.substring(start, start + count)
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            broke = -1
            if (state.silent || state.replaying) return
            state.history.edited(start, removed, s.substring(start, start + count), SystemClock.uptimeMillis(), joined = continuing)
            state.historyChanged()
            if (!continuing && !state.inserting && LocalEdits.typedBreak(s, start, count, composing)) broke = start + count
        }

        override fun afterTextChanged(s: Editable) {
            val at = broke
            broke = -1
            if (at >= 0) {
                LocalEdits.newline(s, at)?.let {
                    continuing = true
                    with(EditorState) { apply(it) }
                    continuing = false
                }
            }
            if (!continuing && !state.silent && state.uses(this@NoteEditText)) {
                state.textChanged(s)
                state.selectionChanged(this@NoteEditText)
            }
        }
    }
}
