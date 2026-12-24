package io.github.alexglezfelix.metalmind

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexglezfelix.metalmind.core.FileEditJournal
import io.github.alexglezfelix.metalmind.core.NoteEdit
import io.github.alexglezfelix.metalmind.core.NoteFiles
import io.github.alexglezfelix.metalmind.core.NoteHandle
import io.github.alexglezfelix.metalmind.core.NoteVersion
import io.github.alexglezfelix.metalmind.core.NoteWriter
import io.github.alexglezfelix.metalmind.core.Recovery
import io.github.alexglezfelix.metalmind.core.SaveResult
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Editar una nota por SAF en el almacenamiento de verdad, con otro programa
 * (el shell, como lo haría Syncthing) reemplazándola o borrándola en medio.
 * Usa la carpeta que la app ya tenga elegida; sin ella, se salta. Solo toca
 * las notas que crea, y las borra.
 */
@RunWith(AndroidJUnit4::class)
class NoteWriterDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val files = SafNoteFiles(resolver)
    private val journalDir = File(context.cacheDir, "prueba-ediciones")
    private lateinit var tree: Uri

    /** La carpeta elegida, para el shell. */
    private lateinit var path: String

    @Before
    fun elegirCarpeta() {
        val folder = VaultSettings(context).folder
        assumeTrue("la app no tiene carpeta elegida", folder != null)
        tree = folder!!
        val id = DocumentsContract.getTreeDocumentId(tree)
        // Android 10 llama `home:` a Documents.
        assumeTrue("solo en el almacenamiento interno: $id", id.startsWith("primary:") || id.startsWith("home:"))
        path = "/sdcard/" + id.removePrefix("primary:").replaceFirst("home:", "Documents/")
        limpiar()
    }

    @After
    fun limpiar() {
        journalDir.deleteRecursively()
        if (::path.isInitialized) for (name in listOf(NOTE, REMOTE)) shell("rm -f $path/$name")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { String(it.readBytes()) }

    private fun create(name: String, text: String): String {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        assertTrue("ya existe $name", SafNoteFolder(resolver, tree).create(name, text))
        val id = DocumentsContract.getDocumentId(folder).trimEnd('/') + "/" + name
        return DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
    }

    private fun writer(files: NoteFiles = this.files) = NoteWriter(files, FileEditJournal(journalDir))

    private fun text(note: String): String? = files.read(note)?.let { String(it) }

    /** Corre [action] justo antes del paso [at] de los que hace [NoteWriter] con la nota ya abierta. */
    private inner class Interrupted(private val at: Step, private val action: () -> Unit) : NoteFiles by files {
        override fun open(note: String): NoteHandle? {
            val file = files.open(note) ?: return null
            fun before(step: Step) {
                if (step == at) action()
            }
            return object : NoteHandle by file {
                override fun read(): ByteArray {
                    before(Step.Read)
                    return file.read()
                }

                override fun write(at: Int, bytes: ByteArray) {
                    // En dos partes, para poder parar en medio.
                    val half = bytes.size / 2
                    before(Step.Write)
                    file.write(at, bytes.copyOf(half))
                    before(Step.HalfWritten)
                    file.write(at + half, bytes.copyOfRange(half, bytes.size))
                }

                override fun sync() {
                    before(Step.Sync)
                    file.sync()
                }

                override fun close() {
                    before(Step.Close)
                    file.close()
                }
            }
        }
    }

    private enum class Step { Read, Write, HalfWritten, Sync, Close }

    @Test
    fun agregaYCambiaUnRenglónSinTocarLoDemás() {
        val original = "\uFEFFcancio\u0301n\r\n- [ ] uno\r\n- [ ] uno"
        val note = create(NOTE, original)
        // SafNoteFolder pone un salto al final solo si se lo dan: aquí no hay.
        assertEquals(original, text(note))

        assertEquals(SaveResult.Saved, writer().save(note, NoteEdit.Append("ñandú 😀")))
        assertEquals("$original\r\nñandú 😀\r\n", text(note))

        val seen = NoteVersion.of(files.read(note)!!)
        assertEquals(SaveResult.Saved, writer().save(note, NoteEdit.ReplaceLine(seen, 1, "- [x] uno")))
        assertEquals("\uFEFFcancio\u0301n\r\n- [x] uno\r\n- [ ] uno\r\nñandú 😀\r\n", text(note))

        val now = NoteVersion.of(files.read(note)!!)
        assertEquals(SaveResult.Saved, writer().save(note, NoteEdit.ReplaceLine(now, 3, "")))
        // Lo mismo que ven los demás programas, y nada pendiente ni archivos de más.
        assertEquals("\uFEFFcancio\u0301n\r\n- [x] uno\r\n- [ ] uno\r\n\r\n", shell("cat $path/$NOTE"))
        assertEquals(0, writer().unresolved().size)
        assertEquals(SaveResult.Changed, writer().save(note, NoteEdit.ReplaceLine(seen, 1, "x")))
    }

    @Test
    fun reemplazadaConRenameAMediaEscrituraNoSePierdeLoRemoto() {
        for (step in Step.entries) {
            limpiar()
            val note = create(NOTE, LOCAL)
            create(REMOTE, REMOTE_TEXT)
            var replaced = false
            val files = Interrupted(step) {
                if (!replaced) assertEquals("$step", "", shell("mv -f $path/$REMOTE $path/$NOTE"))
                replaced = true
            }
            val result = writer(files).save(note, NoteEdit.Append("agregado en el teléfono"))

            assertTrue("$step", replaced)
            assertEquals("$step", REMOTE_TEXT, shell("cat $path/$NOTE"))
            assertEquals("$step", REMOTE_TEXT, text(note))
            // Se detecta, lo escrito sigue en la app, y recuperar tampoco la toca.
            assertTrue("$step: $result", result is SaveResult.Unfinished)
            val pending = writer().unresolved().single()
            assertEquals("$step", "agregado en el teléfono", pending.text)
            assertEquals("$step", Recovery.Changed, writer().recover(pending))
            assertEquals("$step", REMOTE_TEXT, text(note))
        }
    }

    @Test
    fun reemplazadaAntesDeAbrirSeAgregaALaNueva() {
        val note = create(NOTE, LOCAL)
        create(REMOTE, REMOTE_TEXT)
        var opened = false
        val files = object : NoteFiles by files {
            override fun open(note: String): NoteHandle? {
                if (!opened) shell("mv -f $path/$REMOTE $path/$NOTE")
                opened = true
                return this@NoteWriterDeviceTest.files.open(note)
            }
        }
        assertEquals(SaveResult.Saved, writer(files).save(note, NoteEdit.Append("mío")))
        assertEquals(REMOTE_TEXT + "mío\n", text(note))
    }

    @Test
    fun borradaNoReaparece() {
        val note = create(NOTE, LOCAL)
        shell("rm $path/$NOTE")
        assertEquals(null, files.read(note))
        assertEquals(null, files.open(note))
        assertEquals(SaveResult.Gone, writer().save(note, NoteEdit.Append("x")))
        assertEquals("", shell("ls $path").lines().filter { it == NOTE }.joinToString())

        // Y borrada con la nota ya abierta.
        for (step in Step.entries) {
            limpiar()
            val again = create(NOTE, LOCAL)
            writer(Interrupted(step) { shell("rm -f $path/$NOTE") }).save(again, NoteEdit.Append("x"))
            assertEquals("$step", "", shell("ls $path").lines().filter { it == NOTE }.joinToString())
            for (pending in writer().unresolved()) assertEquals("$step", Recovery.Gone, writer().recover(pending))
            assertEquals("$step", "", shell("ls $path").lines().filter { it == NOTE }.joinToString())
        }
    }

    /** Sin permiso para la carpeta no se sabe si la nota está: no puede decir que la borraron. */
    @Test
    fun sinAccesoNoEsBorrada() {
        val other = DocumentsContract.buildTreeDocumentUri(tree.authority, "primary:Otra")
        val note = DocumentsContract.buildDocumentUriUsingTree(other, "primary:Otra/$NOTE").toString()
        assertThrows(IOException::class.java) { files.read(note) }
        assertThrows(IOException::class.java) { files.open(note) }
        assertThrows(IOException::class.java) { writer().save(note, NoteEdit.Append("x")) }
        assertEquals(0, writer().unresolved().size)
    }

    private companion object {
        const val NOTE = "prueba-edicion.md"
        const val REMOTE = "prueba-edicion-remota.md"
        const val LOCAL = "# Local\n\nuno\n"
        const val REMOTE_TEXT = "# Remota\n\nLa versión de la computadora, más larga que la del teléfono.\n"
    }
}
