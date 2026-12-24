package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.ConflictInfo
import io.github.alexglezfelix.metalmind.core.RelativeDate
import io.github.alexglezfelix.metalmind.core.VaultIndex
import io.github.alexglezfelix.metalmind.core.conflictInfo

/**
 * En la barra de una nota que Syncthing encontró cambiada en dos equipos: lleva
 * de la nota a sus copias y de una copia a la nota. Solo abre notas; juntarlas
 * se hace en el escritorio. En las demás notas no sale.
 */
@Composable
fun ConflictButton(index: VaultIndex, path: String, onOpen: (String) -> Unit) {
    val info = remember(index, path) { index.conflictInfo(path) } ?: return
    var menu by remember(path) { mutableStateOf(false) }

    @Composable
    fun Explain(text: String) = Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    )

    @Composable
    fun Open(label: String, id: String) = DropdownMenuItem(
        text = { Text(label) },
        onClick = {
            menu = false
            onOpen(id)
        },
    )

    Box {
        IconButton(onClick = { menu = true }) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = stringResource(
                    if (info is ConflictInfo.Copy) R.string.conflict_copy else R.string.conflict_has_copies,
                ),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            when (info) {
                is ConflictInfo.Copies -> {
                    Explain(stringResource(R.string.conflict_copies_explain))
                    for ((id, conflict) in info.copies) {
                        Open(stringResource(R.string.conflict_open_copy, RelativeDate.moment(conflict.at)), id)
                    }
                }
                is ConflictInfo.Copy -> {
                    Explain(stringResource(R.string.conflict_copy_explain, RelativeDate.moment(info.conflict.at)))
                    val original = info.original
                    if (original != null) {
                        Open(stringResource(R.string.conflict_open_original), original)
                    } else {
                        Explain(stringResource(R.string.conflict_original_gone))
                    }
                }
            }
        }
    }
}
