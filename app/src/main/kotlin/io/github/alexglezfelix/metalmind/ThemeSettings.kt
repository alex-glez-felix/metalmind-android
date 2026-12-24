package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.ConfigProblem
import io.github.alexglezfelix.metalmind.core.PhoneConfig
import io.github.alexglezfelix.metalmind.core.Setting
import io.github.alexglezfelix.metalmind.core.ThemeChoice
import io.github.alexglezfelix.metalmind.core.Themes
import kotlinx.coroutines.launch

/** Los colores de la app: los del teléfono, un tema, o uno en claro y otro en oscuro. */
@Composable
fun ThemeSettings() {
    val context = LocalContext.current
    val appearance = remember { Appearance.of(context) }
    val state by appearance.state.collectAsState()
    val scope = rememberCoroutineScope()

    // Se releen al volver: lo normal es editar el tema en otro lado y venir a verlo.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    var options by remember { mutableStateOf<List<ThemeOption>>(emptyList()) }
    var badFiles by remember { mutableStateOf<List<ConfigProblem>>(emptyList()) }
    LaunchedEffect(resumes) {
        val (themes, problems) = appearance.options()
        options = themes
        badFiles = problems
    }
    fun choose(choice: ThemeChoice) {
        scope.launch { appearance.chooseTheme(choice) }
    }

    /** El tema que se está cambiando: `null`, el de siempre; si no, el de claro o el de oscuro. */
    var picking by rememberSaveable { mutableStateOf<String?>(null) }

    SectionTitle(stringResource(R.string.settings_theme))
    val choice = state.choice
    val bySystem = choice as? ThemeChoice.BySystem
    val systemDark = isSystemInDarkTheme()
    val look = LocalLook.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = bySystem != null, role = Role.Switch, onValueChange = { on ->
                choose(if (on) bySystem(choice.name(systemDark), look.dark) else ThemeChoice.Always(choice.name(systemDark)))
            })
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.theme_by_system), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.theme_by_system_explain),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = bySystem != null, onCheckedChange = null)
    }
    if (bySystem == null) {
        ThemeRow(stringResource(R.string.theme), choice.name(dark = false)) { picking = ALWAYS }
    } else {
        ThemeRow(stringResource(R.string.theme_light), bySystem.light) { picking = LIGHT }
        ThemeRow(stringResource(R.string.theme_dark), bySystem.dark) { picking = DARK }
    }
    SettingOrigin(state.theme) { scope.launch { appearance.chooseTheme(null) } }
    Problems((state.problems + badFiles).distinct())
    Text(
        stringResource(R.string.theme_explain, Themes.FOLDER, PhoneConfig.FILE),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )

    picking?.let { which ->
        ThemePicker(
            title = stringResource(
                when (which) {
                    LIGHT -> R.string.theme_light
                    DARK -> R.string.theme_dark
                    else -> R.string.theme
                },
            ),
            options = options,
            selected = choice.name(dark = which == DARK),
            onPick = { name ->
                choose(
                    when (which) {
                        LIGHT -> ThemeChoice.BySystem(light = name, dark = choice.name(dark = true))
                        DARK -> ThemeChoice.BySystem(light = choice.name(dark = false), dark = name)
                        else -> ThemeChoice.Always(name)
                    },
                )
                picking = null
            },
            onClose = { picking = null },
        )
    }
}

/** Avisa en [snackbar] si el tema elegido o el archivo de ajustes tienen algo mal; en Ajustes queda a la vista. */
@Composable
fun ThemeNotice(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val appearance = remember { Appearance.of(context) }
    val state by appearance.state.collectAsState()
    val message = stringResource(R.string.theme_problem)
    val problem = state.problems.firstOrNull()
    LaunchedEffect(problem) {
        if (problem != null && appearance.announce(problem)) {
            snackbar.showSnackbar(message.format(problem), withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
}

/** Al separar claro y oscuro, el tema que se veía se queda en el lado que le toca. */
private fun bySystem(theme: String, dark: Boolean): ThemeChoice = when {
    theme == ThemeChoice.PHONE -> ThemeChoice.BySystem(light = Themes.LIGHT, dark = Themes.DARK)
    dark -> ThemeChoice.BySystem(light = Themes.LIGHT, dark = theme)
    else -> ThemeChoice.BySystem(light = theme, dark = Themes.DARK)
}

@Composable
private fun themeLabel(name: String): String = when (name) {
    ThemeChoice.PHONE -> stringResource(R.string.theme_phone)
    Themes.DARK -> stringResource(R.string.theme_metalmind_dark)
    Themes.LIGHT -> stringResource(R.string.theme_metalmind_light)
    else -> name
}

@Composable
private fun ThemeRow(label: String, theme: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(themeLabel(theme), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/** De dónde sale un ajuste, si no es lo de fábrica, y cómo quitar lo elegido aquí. */
@Composable
fun SettingOrigin(setting: Setting<*>, onReset: () -> Unit) {
    when (setting.origin) {
        Setting.Origin.Factory -> Unit
        Setting.Origin.File -> Text(
            stringResource(R.string.setting_from_file, PhoneConfig.FILE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Setting.Origin.App -> TextButton(onClick = onReset, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(stringResource(if (setting.file == null) R.string.setting_reset else R.string.setting_use_file))
        }
    }
}

/** Lo que está mal en los archivos del vault, con su línea. */
@Composable
fun Problems(problems: List<ConfigProblem>) {
    for (problem in problems.take(MAX_PROBLEMS)) {
        Text(
            problem.toString(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
    val more = problems.size - MAX_PROBLEMS
    if (more > 0) {
        Text(
            stringResource(R.string.more_problems, more),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ThemePicker(title: String, options: List<ThemeOption>, selected: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val phone = remember(systemDark) { Look.phone(context, systemDark) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
        text = {
            LazyColumn(Modifier.selectableGroup()) {
                item {
                    PickerRow(themeLabel(ThemeChoice.PHONE), stringResource(R.string.theme_phone_explain), phone, ThemeChoice.PHONE == selected) {
                        onPick(ThemeChoice.PHONE)
                    }
                }
                items(options, key = { it.name }) { option ->
                    val look = remember(option) { option.theme?.let(Look::of) }
                    val detail = option.problems.firstOrNull()?.toString().takeIf { look == null }
                        ?: stringResource(R.string.theme_from_vault).takeIf { option.fromVault }
                    PickerRow(themeLabel(option.name), detail, look, option.name == selected) { onPick(option.name) }
                }
            }
        },
    )
}

/** Un tema con su muestra. Sin [look] no carga: se ve por qué, y no se puede elegir. */
@Composable
private fun PickerRow(label: String, detail: String?, look: Look?, selected: Boolean, onPick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, enabled = look != null, role = Role.RadioButton, onClick = onPick)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = look != null)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (look == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (look != null) Sample(look)
    }
}

/** Una página en miniatura: el fondo del tema, un renglón de texto, un link, un tag y el acento. */
@Composable
private fun Sample(look: Look) {
    Canvas(Modifier.size(width = 52.dp, height = 36.dp)) {
        val corner = CornerRadius(6.dp.toPx())
        drawRoundRect(look.scheme.background, cornerRadius = corner)
        drawRoundRect(look.scheme.outline, cornerRadius = corner, style = Stroke(1.dp.toPx()))
        val lines = listOf(
            listOf(look.note.heading to 0.55f),
            listOf(look.note.text to 0.35f, look.note.link to 0.3f),
            listOf(look.note.tag to 0.25f, look.scheme.primary to 0.4f),
        )
        val bar = 4.dp.toPx()
        lines.forEachIndexed { n, parts ->
            var x = 7.dp.toPx()
            for ((color, share) in parts) {
                val width = size.width * share
                drawRoundRect(color, Offset(x, 8.dp.toPx() + n * 8.dp.toPx()), Size(width, bar), CornerRadius(bar / 2))
                x += width + 3.dp.toPx()
            }
        }
    }
}

private const val ALWAYS = "siempre"
private const val LIGHT = "claro"
private const val DARK = "oscuro"
private const val MAX_PROBLEMS = 5
