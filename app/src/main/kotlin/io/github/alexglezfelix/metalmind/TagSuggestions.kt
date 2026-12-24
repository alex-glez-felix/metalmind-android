package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.TagSuggestion

/** La fila de tags sobre el teclado mientras se escribe un `#tag`. */
@Composable
fun TagSuggestions(suggestions: List<TagSuggestion>, onPick: (TagSuggestion) -> Unit) {
    val look = LocalLook.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (suggestion in suggestions) {
                val color = look.tagColor(suggestion.color)
                val alias = suggestion.alias
                SuggestionChip(
                    onClick = { onPick(suggestion) },
                    icon = suggestion.icon?.let { { TagMark(it, color ?: MaterialTheme.colorScheme.onSurfaceVariant) } },
                    label = {
                        Text(
                            // Se escribió un alias: que se vea por qué sale este.
                            if (alias == null) "#${suggestion.name}" else stringResource(R.string.tag_with_alias, suggestion.name, alias),
                            color = color ?: Color.Unspecified,
                        )
                    },
                )
            }
        }
    }
}
