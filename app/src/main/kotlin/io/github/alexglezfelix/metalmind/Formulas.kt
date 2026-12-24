package io.github.alexglezfelix.metalmind

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import io.github.alexglezfelix.metalmind.core.NoteDocument
import io.ratex.DisplayList
import io.ratex.RaTeXEngine
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max

/** Una fórmula de la nota: su LaTeX, y si va en bloque (`$$…$$`). */
data class FormulaSource(val latex: String, val display: Boolean)

/** Las fórmulas de una nota ya compuestas. La que no se pudo componer no está, y se ve como está escrita. */
typealias Formulas = Map<FormulaSource, DisplayList>

/**
 * Las fórmulas de [document], o `null` mientras se componen: se espera a tenerlas
 * para que la nota no salte al llegar. Una nota sin fórmulas no carga nada.
 */
@Composable
fun rememberFormulas(document: NoteDocument?, color: Int): Formulas? {
    val sources = remember(document) {
        document?.formulas?.mapTo(LinkedHashSet()) { FormulaSource(it.latex, it.display) }.orEmpty()
    }
    val context = LocalContext.current.applicationContext
    // Con otro color (al cambiar de tema) se ven las de antes hasta tener las nuevas.
    var done by remember(sources) { mutableStateOf<Formulas?>(if (sources.isEmpty()) emptyMap() else null) }
    LaunchedEffect(sources, color) {
        if (sources.isNotEmpty()) done = FormulaEngine.compose(context, sources, color)
    }
    return done
}

/** RaTeX, el mismo motor de fórmulas que usa Metalmind en el escritorio: sin red ni WebView. */
internal object FormulaEngine {
    /** Más larga que esto no es una fórmula de una nota. */
    private const val MAX_CHARS = 10_000

    /** Aparte y con pila de sobra: es código nativo recursivo, y ahí desbordarla cerraría la app. */
    private val thread = Executors.newSingleThreadExecutor { work ->
        Thread(null, work, "formulas", 8L shl 20).apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /** Lo último compuesto, también lo que falló (`list` en `null`). */
    private class Composed(val list: DisplayList?)

    private val cache = LruCache<Pair<FormulaSource, Int>, Composed>(500)

    suspend fun compose(context: Context, sources: Set<FormulaSource>, color: Int): Formulas = withContext(thread) {
        val formulas = HashMap<FormulaSource, DisplayList>()
        try {
            RaTeXFontLoader.ensureLoaded(context)
            for (source in sources) {
                ensureActive()
                val key = source to color
                val composed = cache.get(key) ?: Composed(compose(source, color)).also { cache.put(key, it) }
                composed.list?.let { formulas[source] = it }
            }
        } catch (_: LinkageError) {
            // Un teléfono sin la biblioteca para su procesador: las fórmulas, como están escritas.
        }
        formulas
    }

    private fun compose(source: FormulaSource, color: Int): DisplayList? {
        if (source.latex.length > MAX_CHARS) return null
        return try {
            RaTeXEngine.parseBlocking(source.latex, source.display, color)
                .takeIf { it.width > 0 && it.width.isFinite() && it.height.isFinite() && it.depth.isFinite() }
        } catch (_: Exception) {
            // Lo que no entiende (`RaTeXException`), o un carácter nulo.
            null
        }
    }
}

/** Una fórmula a la medida del texto de al lado, para dibujarla dentro de él. */
class PlacedFormula private constructor(
    private val renderer: RaTeXRenderer,
    private val fontPx: Float,
    private val width: Float,
    private val height: Float,
    private val baseline: Float,
) {
    /**
     * Su alto en em. Las medidas van en em y no en sp: con letra grande, Android 14
     * agranda menos los sp grandes, y el hueco de una fórmula salía de otro tamaño.
     */
    val heightEm: Float get() = height / fontPx

    fun inline() = InlineTextContent(
        Placeholder((width / fontPx).em, heightEm.em, PlaceholderVerticalAlign.TextCenter),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // El hueco puede salir redondeado: se ajusta a lo que mida.
            scale(size.width / width, pivot = Offset(0f, baseline)) {
                drawIntoCanvas { canvas ->
                    canvas.save()
                    canvas.translate(0f, baseline - renderer.heightPx)
                    renderer.draw(canvas.nativeCanvas)
                    canvas.restore()
                }
            }
        }
    }

    companion object {
        /** Las letras de KaTeX son más chicas que las de Android al mismo tamaño. */
        private const val SCALE = 1.12f

        /** Hasta cuánto se encoge una fórmula en la línea para que quepa; más, ya no se lee. */
        private const val MIN_SHRINK = 0.6f

        /**
         * [list] junto a un texto de [fontPx] píxeles, o `null` si no cabe en
         * [room] ni encogida.
         */
        fun of(list: DisplayList, fontPx: Float, room: Int): PlacedFormula? {
            val natural = (list.width * fontPx * SCALE).toFloat()
            val shrink = if (natural <= room) 1f else room / natural
            if (shrink < MIN_SHRINK) return null
            val renderer = RaTeXRenderer(list, fontPx * SCALE * shrink) { RaTeXFontLoader.getTypeface(it) }
            // Compose centra el hueco en la altura de las letras. Con el mismo
            // sitio arriba y abajo de ese centro, la línea base queda en la del texto.
            val metrics = Paint().apply { typeface = Typeface.DEFAULT; textSize = fontPx }.fontMetrics
            val center = (-metrics.ascent - metrics.descent) / 2
            val half = ceil(max(renderer.heightPx - center, renderer.depthPx + center))
            return PlacedFormula(renderer, fontPx, ceil(renderer.widthPx), 2 * half, baseline = half + center)
        }
    }
}
