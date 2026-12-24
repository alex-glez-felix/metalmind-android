package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.Heading
import kotlinx.coroutines.launch

/** El índice de la nota: sus encabezados, con el de donde se va ([current]) marcado. Tocar uno lleva a él. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteOutline(headings: List<Heading>, current: Int, onPick: (Heading) -> Unit, onClose: () -> Unit) {
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    // Una nota que empieza en `##` no se ve sangrada entera.
    val top = headings.minOf { it.level }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet) {
        Text(
            stringResource(R.string.outline),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
        )
        LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, current - 2))) {
            itemsIndexed(headings) { n, heading ->
                val here = n == current
                Text(
                    heading.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (heading.level == top) FontWeight.Bold else null,
                    color = if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onPick(heading)
                            scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }
                        }
                        .semantics { selected = here }
                        .padding(start = 24.dp + 16.dp * (heading.level - top), end = 24.dp, top = 12.dp, bottom = 12.dp),
                )
            }
        }
    }
}
