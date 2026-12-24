package io.github.alexglezfelix.metalmind

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.Backlink
import io.github.alexglezfelix.metalmind.core.BacklinkLine
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Las notas que enlazan a la nota [id], o `null` mientras se buscan en otro
 * hilo. Las que ya se buscaron salen enseguida: al volver con Atrás, la nota
 * queda donde estaba.
 */
@Composable
fun rememberBacklinks(index: VaultIndex?, id: String?): List<Backlink>? {
    // Si el índice cambia, los de antes se siguen viendo hasta tener los nuevos.
    var links by remember(id) { mutableStateOf(id?.let { index?.knownBacklinks(it) }) }
    LaunchedEffect(index, id) {
        if (index == null || id == null) return@LaunchedEffect
        links = index.knownBacklinks(id) ?: withContext(Dispatchers.Default) { index.backlinks(id) { ensureActive() } }
    }
    return links
}

/** Al final de la nota, quién la enlaza y en qué renglón. Sin ninguna, no sale nada. */
fun LazyListScope.backlinks(links: List<Backlink>?, onOpen: (String) -> Unit) {
    if (links == null) {
        item(contentType = "backlinks-title") { BacklinksTitle(stringResource(R.string.backlinks_searching)) }
        return
    }
    if (links.isEmpty()) return
    item(contentType = "backlinks-title") { BacklinksTitle(pluralStringResource(R.plurals.backlinks, links.size, links.size)) }
    items(links, contentType = { "backlink" }) { link -> DisableSelection { BacklinkRow(link) { onOpen(link.id) } } }
}

@Composable
private fun BacklinksTitle(title: String) {
    DisableSelection {
        Column(Modifier.padding(top = 32.dp)) {
            HorizontalDivider()
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
            )
        }
    }
}

@Composable
private fun BacklinkRow(link: Backlink, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(link.title, style = type.bodyLarge, fontWeight = FontWeight.Medium, color = scheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (link.folder.isNotEmpty()) {
            Text(link.folder, style = type.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        for (line in link.lines.take(MAX_LINES)) BacklinkText(line)
        val more = link.lines.size - MAX_LINES
        if (more > 0) {
            Text(pluralStringResource(R.plurals.backlinks_more, more, more), style = type.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BacklinkText(line: BacklinkLine) {
    val mark = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    val text = buildAnnotatedString {
        append(line.text)
        for (link in line.links) addStyle(mark, link.first, link.last + 1)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** Renglones de una misma nota que se enseñan; los demás se cuentan. */
private const val MAX_LINES = 4
