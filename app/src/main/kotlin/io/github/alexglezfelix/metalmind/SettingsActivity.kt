package io.github.alexglezfelix.metalmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Los ajustes encima de la búsqueda o la captura: Atrás vuelve a la nota de donde se vino. */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = VaultSettings(applicationContext)
        val folder = settings.folder
        if (folder == null) {
            finish()
            return
        }
        setContent {
            MetalmindTheme {
                var tree by remember { mutableStateOf(folder) }
                val pickFolder = rememberFolderPicker(settings) { tree = it }
                SettingsScreen(settings, tree, onChangeFolder = { pickFolder(tree) }, onBack = ::finish)
            }
        }
    }
}
