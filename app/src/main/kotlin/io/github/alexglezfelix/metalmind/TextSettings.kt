package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.NoteMarkdown
import io.github.alexglezfelix.metalmind.core.Setting
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** El tamaño de la letra de la app, y el interlineado y el margen de las notas. */
@Composable
fun TextSettings() {
    val context = LocalContext.current
    val appearance = remember { Appearance.of(context) }
    val state by appearance.state.collectAsState()
    val scope = rememberCoroutineScope()
    val now = LocalReading.current

    // Mientras se arrastra solo cambia la muestra: si cambiara la pantalla, el control se iría del dedo.
    val savedSize = state.fontSize.value ?: Appearance.FONT_SIZE
    val savedLine = now.lineHeight ?: MATERIAL_LINE_HEIGHT
    val savedPadding = now.padding.value
    var size by remember(savedSize) { mutableFloatStateOf(savedSize) }
    var line by remember(savedLine) { mutableFloatStateOf(savedLine) }
    var padding by remember(savedPadding) { mutableFloatStateOf(savedPadding) }

    SectionTitle(stringResource(R.string.settings_text))
    SettingSlider(
        stringResource(R.string.font_size), size, 12f..24f, step = 1f, state.fontSize,
        onChange = { size = it },
        onDone = { scope.launch { appearance.chooseFontSize(size) } },
        onReset = { scope.launch { appearance.chooseFontSize(null) } },
    )
    SettingSlider(
        stringResource(R.string.line_height), line, 1.1f..2f, step = 0.1f, state.lineHeight,
        onChange = { line = it },
        onDone = { scope.launch { appearance.chooseLineHeight(line) } },
        onReset = { scope.launch { appearance.chooseLineHeight(null) } },
    )
    SettingSlider(
        stringResource(R.string.note_margin), padding, 0f..48f, step = 4f, state.padding,
        onChange = { padding = it },
        onDone = { scope.launch { appearance.choosePadding(padding) } },
        onReset = { scope.launch { appearance.choosePadding(null) } },
    )
    val changed = line != savedLine || state.lineHeight.value != null
    Preview(
        letters = size / Appearance.FONT_SIZE,
        reading = Reading(now.size, if (changed) line else now.lineHeight, padding.dp),
    )
}

@Composable
private fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    setting: Setting<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
    onReset: () -> Unit,
) {
    val shown = if (value % 1f == 0f) value.toInt().toString() else ((value * 100).roundToInt() / 100f).toString()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            // El archivo puede decir algo fuera de lo que recorre el control.
            value = value.coerceIn(range),
            // Un múltiplo exacto: 1.6 y no 1.6000001, que no sería lo mismo que en el archivo.
            onValueChange = { onChange((it / step).roundToInt() * (step * 10).roundToInt() / 10f) },
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = ((range.endInclusive - range.start) / step).roundToInt() - 1,
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = shown
            },
        )
    }
    SettingOrigin(setting, onReset)
}

/** Un pedazo de nota con lo que se está eligiendo. */
@Composable
private fun Preview(letters: Float, reading: Reading) {
    val sample = stringResource(R.string.text_sample)
    val pieces = remember(sample) { notePieces(NoteMarkdown.parse(sample).blocks) }
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = remember(letters) { Typography().times(letters) }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = typography) {
        CompositionLocalProvider(LocalReading provides reading) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .border(1.dp, look.note.line, RoundedCornerShape(8.dp))
                    .padding(horizontal = reading.padding, vertical = 12.dp),
            ) {
                val width = constraints.maxWidth
                val text = remember(look, width, measurer, density) {
                    NoteTextStyle(look.note, NoteActions({}, {}, {}, {}), width, emptyMap(), look.mathScale, measurer, density, emptyMap())
                }
                Column { for (n in pieces.indices) NoteBlock(pieces, n, text, NoteImages(null, "")) }
            }
        }
    }
}

/** El de `bodyLarge`, que usan las notas sin tema ni ajuste. */
private const val MATERIAL_LINE_HEIGHT = 1.5f
