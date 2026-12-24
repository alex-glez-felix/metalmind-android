package io.github.alexglezfelix.metalmind

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.alexglezfelix.metalmind.core.LinkCompletion
import io.github.alexglezfelix.metalmind.core.TagCompletion
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Las sugerencias para el `#tag` o el `[[link]]` donde está el cursor, o
 * `null` si no hay. Tocar una da el texto ya completado a [onField].
 */
@Composable
fun rememberCompletions(field: TextFieldValue, index: VaultIndex, onField: (TextFieldValue) -> Unit): (@Composable () -> Unit)? {
    val text = field.text
    val cursor = field.selection.end.takeIf { field.selection.collapsed }
    val tagQuery = cursor?.let { TagCompletion.at(text, it) }
    val tags = remember(tagQuery, index) { tagQuery?.let { index.suggestions(it.prefix) }.orEmpty() }
    val linkQuery = cursor?.let { LinkCompletion.at(text, it) }
    val links = remember(linkQuery, index) { linkQuery?.let { index.linkSuggestions(it.prefix) }.orEmpty() }
    // Preparar las notas para `[[` fuera del hilo principal, antes de que se escriba.
    LaunchedEffect(index) { withContext(Dispatchers.Default) { index.linkSuggestions("", 1) } }
    return when {
        linkQuery != null && links.isNotEmpty() -> {
            {
                LinkSuggestions(links) { picked ->
                    val done = LinkCompletion.accept(text, linkQuery, picked.target)
                    onField(TextFieldValue(done.text, TextRange(done.cursor)))
                }
            }
        }
        tagQuery != null && tags.isNotEmpty() -> {
            {
                TagSuggestions(tags) { picked ->
                    val done = TagCompletion.accept(text, tagQuery, picked.name)
                    onField(TextFieldValue(done.text, TextRange(done.cursor)))
                }
            }
        }
        else -> null
    }
}
