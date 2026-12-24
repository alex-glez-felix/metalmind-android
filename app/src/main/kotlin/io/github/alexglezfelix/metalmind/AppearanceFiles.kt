package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.alexglezfelix.metalmind.core.ConfigProblem
import io.github.alexglezfelix.metalmind.core.PhoneConfig
import io.github.alexglezfelix.metalmind.core.ThemeChoice
import io.github.alexglezfelix.metalmind.core.Themes
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Lo que dice el vault de cómo se ve la app: sus temas por nombre, el texto de
 * [PhoneConfig.FILE] y los archivos que no se pueden tomar en cuenta.
 */
class AppearanceFiles private constructor(
    val themes: Map<String, String>,
    val config: String,
    val problems: List<ConfigProblem>,
    private val found: List<Found>,
) {
    private data class Found(val id: String, val name: String, val folder: Boolean, val modified: Long, val size: Long)

    companion object {
        /** Más grande que esto no es un tema: no se lee entero para saberlo. */
        private const val MAX_BYTES = 256 * 1024
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_SIZE,
        )

        /**
         * Lo que hay en `.metalmind/` de la carpeta [tree]; [last] si no cambió
         * nada desde entonces. Solo lee, nunca crea la carpeta.
         *
         * @throws IOException si el vault no se puede leer: no es lo mismo que no tener nada.
         */
        fun read(resolver: ContentResolver, tree: Uri, last: AppearanceFiles?): AppearanceFiles {
            fun List<Found>.open(folder: String): List<Found> =
                firstOrNull { it.folder && it.name == folder }?.let { children(resolver, tree, it.id) }.orEmpty()
            val (metalmind, themesFolder) = Themes.FOLDER.split('/')
            val own = children(resolver, tree, DocumentsContract.getTreeDocumentId(tree)).open(metalmind)
            val config = own.firstOrNull { !it.folder && "$metalmind/${it.name}" == PhoneConfig.FILE }
            val themeFiles = own.open(themesFolder)
                // Ocultos, temporales y copias en conflicto de Syncthing.
                .filter { !it.folder && !it.name.startsWith('.') && !it.name.startsWith('~') && ".sync-conflict-" !in it.name }
                .sortedBy { it.name }
            val found = themeFiles + listOfNotNull(config)
            if (last != null && last.found == found) return last

            val themes = LinkedHashMap<String, String>()
            val problems = ArrayList<ConfigProblem>()
            for (file in themeFiles) {
                val path = "${Themes.FOLDER}/${file.name}"
                val name = file.name.removeSuffix(".yaml")
                when {
                    file.name.endsWith(".yml") -> problems += ConfigProblem("un tema termina en `.yaml`", path)
                    !file.name.endsWith(".yaml") -> Unit
                    !Themes.isName(name) -> problems += ConfigProblem("el nombre de un tema solo lleva letras, números, `-` y `_`", path)
                    name == ThemeChoice.PHONE -> problems += ConfigProblem("`$name` son los colores del teléfono: ponle otro nombre", path)
                    else -> themes[name] = text(resolver, tree, file.id)
                }
            }
            return AppearanceFiles(themes, config?.let { text(resolver, tree, it.id) }.orEmpty(), problems, found)
        }

        private fun children(resolver: ContentResolver, tree: Uri, folder: String): List<Found> {
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
            val cursor = resolver.query(uri, COLUMNS, null, null, null) ?: throw IOException("no se pudo listar $folder")
            return cursor.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        add(Found(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3), c.getLong(4)))
                    }
                }
            }
        }

        private fun text(resolver: ContentResolver, tree: Uri, id: String): String {
            val input = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id)) ?: throw IOException("no se pudo abrir $id")
            return input.use {
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                // Uno de más basta para que el lector diga que es demasiado grande.
                while (bytes.size() <= MAX_BYTES) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    bytes.write(buffer, 0, n)
                }
                bytes.toString(Charsets.UTF_8.name())
            }
        }
    }
}
