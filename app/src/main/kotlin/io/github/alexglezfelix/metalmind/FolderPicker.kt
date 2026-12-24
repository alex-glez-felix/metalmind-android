package io.github.alexglezfelix.metalmind

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Abre el selector de carpetas del sistema, en la que se le dé, y guarda la que se elija. */
@Composable
fun rememberFolderPicker(settings: VaultSettings, onChosen: (Uri) -> Unit): (Uri?) -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            settings.choose(tree)
            onChosen(tree)
        }
    }
    return { picker.launch(it) }
}

/** Lo único que se puede hacer sin carpeta: elegirla. Con [lost], había una y se perdió el acceso. */
@Composable
fun ChooseFolder(lost: Boolean, onChoose: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(24.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (lost) {
                Text(stringResource(R.string.folder_lost), color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.choose_folder_explain), modifier = Modifier.fillMaxWidth())
            Button(onClick = onChoose) { Text(stringResource(R.string.choose_folder)) }
        }
    }
}
