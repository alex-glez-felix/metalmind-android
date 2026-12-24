package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.DocumentsContract
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.alexglezfelix.metalmind.core.Block
import io.github.alexglezfelix.metalmind.core.ImageSize
import io.github.alexglezfelix.metalmind.core.NoteFile
import io.github.alexglezfelix.metalmind.core.VaultFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Las imágenes de la carpeta elegida: [files] dice cuáles hay, y con [tree] se leen. */
class VaultImages(val tree: Uri, val files: VaultFiles)

/** Las que incrusta la nota de [notePath]; [vault] es `null` mientras se lista el vault. */
class NoteImages(val vault: VaultImages?, val notePath: String)

private sealed interface Loaded {
    data object Loading : Loaded
    data object Missing : Loaded
    data object Failed : Loaded

    /** [width] es el ancho de la imagen en el archivo, sin reducir. */
    class Shown(val bitmap: Bitmap, val width: Int) : Loaded
}

/** Una imagen del vault al ancho de la nota, o qué pasó si no se puede ver. */
@Composable
fun NoteImage(image: Block.Image, images: NoteImages, colors: NoteColors) {
    val name = image.alt.ifBlank { image.target.substringAfterLast('/') }
    val resolver = LocalContext.current.contentResolver
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val room = with(density) { minOf(maxWidth, image.width?.dp ?: maxWidth).roundToPx() }.coerceAtLeast(1)
        val loaded by produceState<Loaded>(Loaded.Loading, image.target, images.vault, images.notePath, room) {
            val vault = images.vault ?: return@produceState
            val file = vault.files.resolve(image.target, images.notePath)
            value = if (file == null) Loaded.Missing else withContext(Dispatchers.IO) { ImageCache.load(resolver, vault.tree, file, room) }
        }
        when (val now = loaded) {
            // El alto se sabe al leerla: mientras, un hueco.
            Loaded.Loading -> Box(Modifier.height(120.dp))
            Loaded.Missing -> ImageNote(stringResource(R.string.image_missing, image.target), colors)
            Loaded.Failed -> ImageNote(stringResource(R.string.image_failed, name), colors)
            is Loaded.Shown -> Image(
                now.bitmap.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.FillWidth,
                // Un píxel del archivo es un dp, como en el escritorio, sin pasar del ancho.
                modifier = Modifier
                    .width(minOf(maxWidth, (image.width ?: now.width).dp))
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
    }
}

@Composable
private fun ImageNote(message: String, colors: NoteColors) {
    Text(message + LINE_SEPARATOR, color = colors.muted, style = MaterialTheme.typography.bodyMedium)
}

/** Las últimas imágenes leídas, ya reducidas, con un tope de memoria. */
private object ImageCache {
    /** Unos 16 MB: más que una pantalla entera. */
    private const val MAX_PIXELS = 4_000_000

    private class Entry(val shown: Loaded.Shown)

    private val cache = object : LruCache<String, Entry>((Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Entry) = value.shown.bitmap.allocationByteCount
    }

    fun load(resolver: ContentResolver, tree: Uri, file: NoteFile, maxWidth: Int): Loaded {
        val key = "${file.id}\n${file.modified}\n$maxWidth"
        cache.get(key)?.let { return it.shown }
        val source = ImageDecoder.createSource(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, file.id))
        return try {
            var width = 0
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                width = info.size.width
                // Se reduce al leerla: entera nunca está en memoria.
                val (w, h) = ImageSize.fit(info.size.width, info.size.height, maxWidth, MAX_PIXELS)
                decoder.setTargetSize(w, h)
            }
            Loaded.Shown(bitmap, width).also { cache.put(key, Entry(it)) }
        } catch (_: IOException) {
            Loaded.Failed
        } catch (_: RuntimeException) {
            // Sin permiso, o lo que relance el proveedor.
            Loaded.Failed
        } catch (_: OutOfMemoryError) {
            Loaded.Failed
        }
    }
}
