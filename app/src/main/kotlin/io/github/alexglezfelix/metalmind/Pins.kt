package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import io.github.alexglezfelix.metalmind.core.PinStore
import io.github.alexglezfelix.metalmind.core.PinnedNotes

/** Las fijadas de cada vault; las mismas para Inicio, la búsqueda y la captura. */
object Pins {
    private val byVault = HashMap<Uri, PinnedNotes>()

    @Synchronized
    fun of(context: Context, tree: Uri): PinnedNotes = byVault.getOrPut(tree) {
        val prefs = context.applicationContext.getSharedPreferences("fijadas", Context.MODE_PRIVATE)
        PinnedNotes(
            object : PinStore {
                override fun load(): String? = prefs.getString(tree.toString(), null)

                override fun save(pins: String) {
                    prefs.edit().putString(tree.toString(), pins).apply()
                }
            },
        )
    }
}

@Composable
fun rememberPins(tree: Uri): PinnedNotes {
    val context = LocalContext.current
    return remember(tree) { Pins.of(context, tree) }
}

/** Fija la nota abierta o la quita de las fijadas; va en su barra de arriba. */
@Composable
fun PinButton(pins: PinnedNotes, path: String) {
    val paths by pins.paths.collectAsState()
    val pinned = path in paths
    IconButton(onClick = { pins.toggle(path) }) {
        Icon(
            painterResource(if (pinned) R.drawable.ic_pin else R.drawable.ic_pin_outline),
            contentDescription = stringResource(if (pinned) R.string.unpin else R.string.pin),
        )
    }
}
