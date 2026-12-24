package io.github.alexglezfelix.metalmind

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.DailyNote
import io.github.alexglezfelix.metalmind.core.NoteName
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.NoteTitle
import java.time.ZonedDateTime

private enum class DailyField { Folder, Format, Template }

/** La carpeta, el nombre y la plantilla de la nota del día. Cada cambio dice cómo se llamaría la de hoy. */
@Composable
fun DailySettings(settings: VaultSettings, tree: Uri) {
    val context = LocalContext.current
    var daily by remember { mutableStateOf(settings.daily) }
    var editing by rememberSaveable { mutableStateOf<DailyField?>(null) }
    var templates by remember(tree) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(tree) {
        templates = NoteTemplate.list(Vaults.cached(context, tree), settings.templatesFolder).map { it.name }
    }

    fun with(field: DailyField, text: String): DailyNote = when (field) {
        DailyField.Folder -> daily.copy(folder = text.trim().let { if (it.length > 1) it.removeSuffix("/") else it })
        DailyField.Format -> daily.copy(format = text.trim())
        DailyField.Template -> daily.copy(template = NoteTitle.clean(text).ifEmpty { null })
    }

    @Composable
    fun today(of: DailyNote): String? = of.path(ZonedDateTime.now())?.let { stringResource(R.string.daily_today, it + NoteName.EXTENSION) }

    SectionTitle(stringResource(R.string.daily))
    DailyOption(
        stringResource(R.string.daily_folder),
        if (daily.folder.isEmpty()) stringResource(R.string.daily_folder_root) else "${daily.folder}/",
    ) { editing = DailyField.Folder }
    DailyOption(stringResource(R.string.daily_format), daily.format) { editing = DailyField.Format }
    DailyOption(stringResource(R.string.daily_template), daily.template ?: stringResource(R.string.daily_template_none)) {
        editing = DailyField.Template
    }
    Text(
        listOfNotNull(today(daily), stringResource(R.string.settings_daily_explain)).joinToString("\n"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )

    val field = editing ?: return
    TextPrompt(
        title = stringResource(R.string.daily),
        label = stringResource(
            when (field) {
                DailyField.Folder -> R.string.daily_folder_label
                DailyField.Format -> R.string.daily_format_label
                DailyField.Template -> R.string.daily_template_label
            },
        ),
        action = stringResource(R.string.save),
        initial = when (field) {
            DailyField.Folder -> daily.folder
            DailyField.Format -> daily.format
            DailyField.Template -> daily.template.orEmpty()
        },
        check = { text ->
            val next = with(field, text)
            val example = today(next)
            when {
                example == null -> PromptCheck(enabled = false, stringResource(R.string.daily_wrong))
                field != DailyField.Template -> PromptCheck(enabled = true, example)
                // Se puede poner igual: quizá todavía no llegó con la sincronización.
                next.template != null && templates?.contains(next.template) == false ->
                    PromptCheck(enabled = true, stringResource(R.string.daily_template_missing))
                else -> PromptCheck(enabled = true)
            }
        },
        onDone = { text ->
            daily = with(field, text)
            settings.daily = daily
            editing = null
        },
        onDismiss = { editing = null },
        capitalization = KeyboardCapitalization.None,
    )
}

@Composable
private fun DailyOption(label: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
