package io.github.alexglezfelix.metalmind

import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexglezfelix.metalmind.core.AudioRecordings
import io.github.alexglezfelix.metalmind.core.Rescue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** El audio de una nota de voz: el m4a con el códec del sistema y su paso a `recordings/` en el vault. */
@RunWith(AndroidJUnit4::class)
class VoiceRecordingsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Tres segundos de un tono de 440 Hz a 16 kHz. */
    private val tone = tone(440)

    private fun tone(hertz: Int) = ShortArray(3 * 16_000) { (sin(2 * PI * hertz * it / 16_000) * 8000).toInt().toShort() }

    @Test
    fun elM4aSeLeeComoAacConSuDuración() {
        val out = File(context.cacheDir, "prueba.m4a")
        M4aEncoder.encode(tone, out)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(out.path)
            assertEquals(1, extractor.trackCount)
            val format = extractor.getTrackFormat(0)
            assertEquals(MediaFormat.MIMETYPE_AUDIO_AAC, format.getString(MediaFormat.KEY_MIME))
            val seconds = format.getLong(MediaFormat.KEY_DURATION) / 1e6
            assertTrue("dura $seconds s", seconds in 2.8..3.2)
            // 32 kbit/s: unos 12 KB, no los 96 KB del PCM.
            assertTrue("${out.length()} bytes", out.length() in 4_000..30_000)
        } finally {
            extractor.release()
            out.delete()
        }
    }

    /** Usa la carpeta del vault que la app ya tenga elegida; sin ella, se salta. Borra lo que escribe. */
    @Test
    fun cadaGrabaciónVaARecordingsSinPisarNinguna() {
        val tree = VaultSettings(context).folder
        assumeTrue("la app no tiene carpeta elegida", tree != null)
        val recordings = voiceRecordings(context) { tree }
        val before = recordingFiles(tree!!).map { it.second }

        // Dos en el mismo segundo (o con un nombre ya tomado): ninguna pisa a otra.
        val first = recordings.start().save(tone)
        // Con otro sonido: un audio idéntico y con la misma hora se da por ya copiado.
        val second = recordings.start().save(tone(550))

        assertTrue(first != second)
        val after = recordingFiles(tree)
        assertEquals((before + first + second).sorted(), after.map { it.second }.sorted())
        // Ya en el vault, nada queda esperando en la app.
        assertEquals(Rescue(), recordings.rescue())
        assertEquals(emptyList<String>(), waiting())

        for ((id, name) in after) {
            if (name in before) continue
            DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
        }
    }

    /** Un proceso que murió codificando deja un `.part`: no se manda al vault, y solo se borra si es viejo. */
    @Test
    fun loAMedioCodificarNoLlegaAlVault() {
        val dir = File(context.filesDir, "voz/pendientes").apply { mkdirs() }
        val old = File(dir, "viejo.m4a" + AudioRecordings.PARTIAL_SUFFIX).apply { writeText("x") }
        old.setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1000)
        val recent = File(dir, "reciente.m4a" + AudioRecordings.PARTIAL_SUFFIX).apply { writeText("x") }
        try {
            assertEquals(Rescue(), voiceRecordings(context) { null }.rescue())
            assertTrue(!old.exists())
            assertTrue(recent.exists())
        } finally {
            old.delete()
            recent.delete()
        }
    }

    /** Sin carpeta, el audio no se pierde: espera en la app y pasa al vault después. */
    @Test
    fun sinCarpetaElAudioEsperaEnLaApp() {
        val tree = VaultSettings(context).folder
        assumeTrue("la app no tiene carpeta elegida", tree != null)
        var folder: android.net.Uri? = null
        val recordings = voiceRecordings(context) { folder }
        val before = recordingFiles(tree!!).map { it.second }

        val error = runCatching { recordings.start().save(tone(660)) }.exceptionOrNull()
        assertTrue("$error", error?.message?.contains("quedó en la app") == true)
        folder = tree
        assertEquals(Rescue(waiting = 1), recordings.rescue())
        assertEquals(emptyList<String>(), waiting())

        val added = recordingFiles(tree).filter { it.second !in before }
        assertEquals(1, added.size)
        DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, added[0].first))
    }

    /** Lo que deja un proceso que murió grabando pasa al vault como un m4a que se puede abrir, y una sola vez. */
    @Test
    fun loQueSeEstabaGrabandoSeRescata() {
        val tree = VaultSettings(context).folder
        assumeTrue("la app no tiene carpeta elegida", tree != null)
        val before = recordingFiles(tree!!).map { it.second }
        val dir = File(context.filesDir, "voz/pendientes").apply { mkdirs() }
        val pcm = ByteBuffer.allocate(tone.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(tone) }
        File(dir, "2026-12-24-015700.grabando").writeBytes(pcm.array())

        val recordings = voiceRecordings(context) { tree }
        val name = recordings.rescue().cut.single()
        assertEquals(Rescue(), recordings.rescue())
        assertEquals(emptyList<String>(), waiting())

        val added = recordingFiles(tree).filter { it.second !in before }
        assertEquals(listOf(name), added.map { it.second })
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, added.single().first)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val seconds = extractor.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION) / 1e6
            assertTrue("dura $seconds s", seconds in 2.8..3.2)
        } finally {
            extractor.release()
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }

    /** Lo que espera en la app. */
    private fun waiting() = File(context.filesDir, "voz/pendientes").list().orEmpty().toList()

    /** Los archivos de `recordings/`: (id, nombre). */
    private fun recordingFiles(tree: android.net.Uri): List<Pair<String, String>> {
        val resolver = context.contentResolver
        fun children(id: String) = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )!!.use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }
        val root = DocumentsContract.getTreeDocumentId(tree)
        val id = children(root).firstOrNull { it.second.equals(AudioRecordings.FOLDER, ignoreCase = true) }?.first ?: return emptyList()
        return children(id)
    }
}
