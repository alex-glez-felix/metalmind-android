package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.IconSearch
import io.github.alexglezfelix.metalmind.core.NoteSearch
import io.github.alexglezfelix.metalmind.core.TablerIcon
import io.github.alexglezfelix.metalmind.core.Tabler
import io.github.alexglezfelix.metalmind.core.TagColor
import io.github.alexglezfelix.metalmind.core.TagIcon
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Los colores con nombre de una página de tag. El tema da los seis de las
 * pizarras ([Look.palette]); los demás, y todos con los colores del teléfono,
 * son estos.
 */
private val NAMED = mapOf(
    "rojo" to Color(0xFFE5484D),
    "naranja" to Color(0xFFF76B15),
    "amarillo" to Color(0xFFE2A336),
    "verde" to Color(0xFF46A758),
    "cian" to Color(0xFF00A2C7),
    "azul" to Color(0xFF3E7BFA),
    "morado" to Color(0xFF8E4EC6),
    "rosa" to Color(0xFFD6409F),
    "gris" to Color(0xFF8B8D98),
)

/** Los nombres para elegir, en el orden en que se muestran. */
val TAG_COLORS: List<String> = NAMED.keys.toList()

private val SAME = mapOf("purpura" to "morado", "violeta" to "morado", "celeste" to "cian")

/**
 * El color de un tag, llevado lo justo a que se lea en la pantalla, en el panel
 * y en una fila elegida; `null` si su nombre no está en la paleta.
 */
fun Look.tagColor(color: TagColor?): Color? {
    val raw = when (color) {
        null -> return null
        is TagColor.Hex -> Color(0xFF000000 or color.rgb.toLong())
        is TagColor.Named -> {
            val name = NoteSearch.fold(color.name).let { SAME[it] ?: it }
            palette[name] ?: NAMED[name] ?: return null
        }
    }
    return Contrast.legible(raw, listOf(scheme.background, scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.secondaryContainer))
}

/** Los íconos de Tabler ya armados. El set se abre la primera vez que un tag pide uno. */
private object TablerIcons {
    private val set by lazy(Tabler::load)
    private val ready = ConcurrentHashMap<String, ImageVector>()

    fun ready(name: String): ImageVector? = ready[name]

    val names: List<String> get() = set.names

    /** `null` si el set no lo tiene. Lee y descomprime: fuera del hilo principal. */
    fun load(name: String): ImageVector? = ready[name] ?: set[name]?.let(::vector)?.also { ready[name] = it }

    private fun vector(icon: TablerIcon): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            val ink = SolidColor(Color.Black)
            for (shape in icon.paths) {
                addPath(
                    pathData = PathParser().parsePathString(shape.data).toNodes(),
                    fill = ink.takeIf { shape.fill },
                    fillAlpha = shape.alpha,
                    stroke = ink.takeIf { shape.stroke },
                    strokeAlpha = shape.alpha,
                    strokeLineWidth = 2f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}

/** Para buscar entre los íconos. Abre el set: fuera del hilo principal. */
fun iconSearch() = IconSearch(TablerIcons.names)

/**
 * Lo que va delante del nombre de un tag: su ícono o, sin uno que se pueda
 * mostrar, `#`. Es adorno: TalkBack lee el nombre.
 */
@Composable
fun TagMark(icon: TagIcon?, color: Color, modifier: Modifier = Modifier) {
    val name = (icon as? TagIcon.FromSet)?.takeIf { it.set == "tabler" }?.name
    var vector by remember(name) { mutableStateOf(name?.let(TablerIcons::ready)) }
    if (name != null && vector == null) {
        LaunchedEffect(name) { vector = withContext(Dispatchers.IO) { runCatching { TablerIcons.load(name) }.getOrNull() } }
    }
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val drawn = vector
        when {
            drawn != null -> Icon(drawn, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            icon is TagIcon.Emoji -> Text(icon.text, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            else -> Text("#", style = MaterialTheme.typography.titleMedium, color = color)
        }
    }
}
