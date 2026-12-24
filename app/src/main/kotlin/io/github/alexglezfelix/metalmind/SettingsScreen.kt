package io.github.alexglezfelix.metalmind

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.StartScreen

/** Los ajustes de la app. Los de voz siguen en la grabación, donde se usan. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: VaultSettings, tree: Uri, onChangeFolder: () -> Unit, onBack: () -> Unit) {
    var start by remember { mutableStateOf(settings.start) }
    var edit by remember { mutableStateOf(settings.editNotes) }
    var templates by remember { mutableStateOf(settings.templatesFolder) }
    var editingTemplates by rememberSaveable { mutableStateOf(false) }
    if (editingTemplates) {
        TextPrompt(
            title = stringResource(R.string.settings_templates),
            label = stringResource(R.string.settings_templates_label),
            action = stringResource(R.string.save),
            initial = templates,
            check = {
                if (NoteTemplate.folder(it) != null) PromptCheck(enabled = true)
                else PromptCheck(enabled = false, stringResource(R.string.settings_templates_wrong))
            },
            onDone = {
                NoteTemplate.folder(it)?.let { folder ->
                    settings.templatesFolder = folder
                    templates = folder
                }
                editingTemplates = false
            },
            onDismiss = { editingTemplates = false },
            // El escritorio distingue mayúsculas en el nombre de la carpeta.
            capitalization = KeyboardCapitalization.None,
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = { Text(stringResource(R.string.settings)) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.settings_folder))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onChangeFolder)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(SafNoteFolder.label(tree), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.change_folder),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            SectionTitle(stringResource(R.string.settings_edit))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = edit,
                        role = Role.Switch,
                        onValueChange = {
                            settings.editNotes = it
                            edit = it
                        },
                    )
                    .padding(horizontal = 16.dp),
            ) {
                Text(stringResource(R.string.settings_edit_allow), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = edit, onCheckedChange = null, modifier = Modifier.padding(start = 16.dp))
            }
            Text(
                stringResource(R.string.settings_edit_explain),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            HorizontalDivider(Modifier.padding(top = 8.dp))
            SectionTitle(stringResource(R.string.templates))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { editingTemplates = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text("$templates/", style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.change_folder),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Text(
                stringResource(R.string.settings_templates_explain),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            HorizontalDivider(Modifier.padding(top = 8.dp))
            DailySettings(settings, tree)
            HorizontalDivider(Modifier.padding(top = 8.dp))
            ThemeSettings()
            HorizontalDivider(Modifier.padding(top = 8.dp))
            TextSettings()
            HorizontalDivider(Modifier.padding(top = 8.dp))
            SectionTitle(stringResource(R.string.settings_start))
            Column(Modifier.selectableGroup()) {
                for (screen in StartScreen.entries) {
                    StartOption(
                        screen,
                        selected = screen == start,
                        onSelect = {
                            settings.start = screen
                            start = screen
                        },
                    )
                }
            }
            Text(
                stringResource(R.string.settings_start_explain),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun StartOption(screen: StartScreen, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            stringResource(
                when (screen) {
                    StartScreen.Home -> R.string.home
                    StartScreen.Capture -> R.string.capture
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
