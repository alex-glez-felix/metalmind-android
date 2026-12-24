package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.alexglezfelix.metalmind.core.AudioRecordings
import io.github.alexglezfelix.metalmind.core.ChosenFolder
import io.github.alexglezfelix.metalmind.core.ChosenFolder.Child
import io.github.alexglezfelix.metalmind.core.LocalRecordings
import io.github.alexglezfelix.metalmind.core.OpenRecordings
import io.github.alexglezfelix.metalmind.core.RecordingsFolder
import io.github.alexglezfelix.metalmind.core.folderIn
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lo que se graba en este proceso, desde cualquier pantalla. */
private val OPEN = OpenRecordings()

/**
 * Las grabaciones de la app: se escriben en su almacenamiento privado mientras
 * se graba y, ya en m4a, pasan a `recordings/` dentro de la carpeta que dé [folder].
 */
fun voiceRecordings(context: Context, folder: () -> Uri?): LocalRecordings {
    val resolver = context.contentResolver
    return LocalRecordings(
        dir = File(context.filesDir, "voz/pendientes"),
        open = OPEN,
        folder = { folder()?.let { SafRecordings(resolver, it) } },
        encode = M4aEncoder::encode,
        legacyDir = File(context.cacheDir, "voz"),
    )
}

/** Rescata lo que se quedó en la app cada vez que se vuelve a ver, no solo al arrancar. */
@Composable
fun RescueRecordings(tree: Uri) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, tree) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { rescueRecordings(context, tree) }
    }
}

/** El último error del que ya se avisó: no se repite cada vez que se vuelve a la app. */
@Volatile private var lastError: String? = null

/**
 * Pasa al vault lo que se quedó en la app: lo que se estaba grabando cuando se
 * cerró y los audios que no pudieron llegar. Lo que haya que decir va a los
 * avisos, que muestra la pantalla que se esté viendo.
 */
private suspend fun rescueRecordings(context: Context, tree: Uri) = withContext(Dispatchers.IO) {
    val notices = VoiceLeaveNotices.get(context.applicationContext)
    val error = try {
        val done = voiceRecordings(context) { tree }.rescue()
        for (audio in done.cut) {
            notices.add(context.getString(R.string.voice_rescued, "${AudioRecordings.FOLDER}/$audio"))
        }
        if (done.waiting > 0) {
            notices.add(context.resources.getQuantityString(R.plurals.voice_flushed, done.waiting, done.waiting, AudioRecordings.FOLDER))
        }
        done.error
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }
    val message = error?.let { it.message ?: it.javaClass.simpleName }
    if (message != null && message != lastError) notices.add(context.getString(R.string.voice_flush_failed, message))
    lastError = message
}

/** `recordings/` dentro de [tree], con el Storage Access Framework; la crea si falta. */
private class SafRecordings(private val resolver: ContentResolver, private val tree: Uri) : RecordingsFolder {
    private val dir: Uri by lazy { document(AudioRecordings.folderIn(Chosen())) }

    override fun names(): List<String> = children(dir).map { it.name }

    override fun create(name: String, audio: File): Boolean {
        val uri = DocumentsContract.createDocument(resolver, dir, MIME_TYPE, name) ?: throw IOException("no se pudo crear $name")
        if (displayName(uri) != name) {
            // El proveedor no pisa: si el nombre apareció entretanto, lo cambia
            // (`… (1).m4a`). Ese no es el nuestro: se borra y se prueba otro.
            DocumentsContract.deleteDocument(resolver, uri)
            return false
        }
        try {
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("no se pudo abrir $name")
            out.use { o -> audio.inputStream().use { it.copyTo(o) } }
        } catch (e: IOException) {
            // Nada a medias en el vault; el audio sigue en la app.
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return true
    }

    override fun read(name: String): InputStream =
        resolver.openInputStream(find(name)) ?: throw IOException("no se pudo abrir $name")

    override fun delete(name: String) {
        DocumentsContract.deleteDocument(resolver, find(name))
    }

    private fun find(name: String): Uri =
        children(dir).firstOrNull { it.name == name }?.let { document(it.id) }
            ?: throw IOException("$name ya no está en ${AudioRecordings.FOLDER}/")

    private inner class Chosen : ChosenFolder {
        private val root = document(DocumentsContract.getTreeDocumentId(tree))

        override fun children(): List<Child> = children(root)

        override fun createFolder(name: String): Child {
            val uri = DocumentsContract.createDocument(resolver, root, Document.MIME_TYPE_DIR, name)
                ?: throw IOException("no se pudo crear $name/")
            return Child(DocumentsContract.getDocumentId(uri), displayName(uri) ?: name, isFolder = true)
        }

        override fun delete(child: Child) {
            DocumentsContract.deleteDocument(resolver, document(child.id))
        }
    }

    private fun document(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun children(parent: Uri): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("no se pudo listar la carpeta")
        return cursor.use {
            buildList {
                while (it.moveToNext()) add(Child(it.getString(0), it.getString(1), it.getString(2) == Document.MIME_TYPE_DIR))
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private companion object {
        val MIME_TYPE: String = MimeTypeMap.getSingleton().getMimeTypeFromExtension("m4a") ?: "audio/mp4"
    }
}
