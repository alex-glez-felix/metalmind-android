package io.github.alexglezfelix.metalmind.core

import java.util.Locale

/**
 * Las imágenes del vault, para las que incrusta una nota (`![[foto.png]]` o
 * `![texto](fotos/foto.png)`). Sale del mismo recorrido que las notas y no se
 * guarda: solo son rutas.
 */
class VaultFiles(files: List<NoteFile>) {
    private class Entry(val file: NoteFile, val path: String) {
        val key = path.lowercase(Locale.ROOT)
        val depth = path.count { it == '/' }
    }

    private val byName: Map<String, List<Entry>> by lazy {
        files.map { Entry(it, TagName.nfc(it.path)) }.groupBy { it.key.substringAfterLast('/') }
    }

    /**
     * El archivo que nombra [target], escrito en la nota de [from] (su ruta).
     * Como un `[[link]]` (ver [VaultIndex.resolve]): por nombre o por el final
     * de su ruta, sin distinguir mayúsculas, y si empatan el de menos carpetas.
     * Con `./` o `../` es desde la carpeta de la nota, y con `/`, desde la raíz.
     */
    fun resolve(target: String, from: String): NoteFile? {
        val written = TagName.nfc(target.trim())
        val exact = absolute(written, from.substringBeforeLast('/', "")) ?: return null
        val rooted = written.startsWith("/") || written.startsWith("./") || written.startsWith("../")
        val wanted = exact.lowercase(Locale.ROOT)
        if (wanted.isEmpty()) return null
        val folder = TagName.nfc(from).substringBeforeLast('/', "")
        return byName[wanted.substringAfterLast('/')].orEmpty()
            .filter { it.key == wanted || (!rooted && it.key.endsWith("/$wanted")) }
            .minWithOrNull(
                compareBy<Entry> { it.depth }
                    .thenBy { it.path != exact && !it.path.endsWith("/$exact") }
                    // Dos iguales: la que está junto a la nota.
                    .thenBy { it.path.substringBeforeLast('/', "") != folder }
                    .thenBy { it.path },
            )?.file
    }

    companion object {
        /** [target], escrito en una nota de [folder], sin `./` ni `../`; `null` si sale del vault. */
        internal fun absolute(target: String, folder: String): String? {
            if (!target.startsWith("./") && !target.startsWith("../")) return target.removePrefix("/")
            val parts = folder.split('/').filterTo(ArrayList()) { it.isNotEmpty() }
            for (part in target.split('/')) {
                when (part) {
                    "", "." -> Unit
                    ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                    else -> parts += part
                }
            }
            return parts.joinToString("/")
        }

        /** Lo que Android sabe dibujar sin bibliotecas; `svg` se reconoce para decir que no se puede. */
        private val EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif", "svg")

        fun isImage(path: String) = path.substringAfterLast('.', "").lowercase(Locale.ROOT) in EXTENSIONS

        val EMPTY = VaultFiles(emptyList())
    }
}

/** A qué tamaño se lee una imagen. */
object ImageSize {
    /**
     * [width] × [height] reducido, sin deformarlo, a [maxWidth] de ancho y
     * [maxPixels] en total: una foto de 50 megapíxeles ocupa 200 MB sin reducir.
     * Nunca la agranda.
     */
    fun fit(width: Int, height: Int, maxWidth: Int, maxPixels: Int): Pair<Int, Int> {
        val pixels = width.toDouble() * height
        val scale = minOf(1.0, maxWidth / width.toDouble(), kotlin.math.sqrt(maxPixels / pixels))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }
}
