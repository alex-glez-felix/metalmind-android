package io.github.alexglezfelix.metalmind.core

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalRecordingsTest {
    /** El proceso muere en este punto: nada lo atrapa, y lo siguiente lo hace otro proceso. */
    private class Killed : Error()

    /** `recordings/` en memoria, sin distinguir mayúsculas. */
    private class FakeFolder : RecordingsFolder {
        val files = LinkedHashMap<String, ByteArray>()
        var fail: Exception? = null
        var readable = true

        /** Cuántos bytes alcanza a copiar antes de que muera el proceso. */
        var dieAfter: Int? = null

        /** Cuántos copia sin dar ningún error. */
        var truncateTo: Int? = null

        private fun key(name: String) = files.keys.firstOrNull { it.equals(name, ignoreCase = true) }

        override fun names() = files.keys.toList().also { fail?.let { throw it } }

        override fun create(name: String, audio: File): Boolean {
            fail?.let { throw it }
            if (key(name) != null) return false
            val bytes = audio.readBytes()
            dieAfter?.let {
                files[name] = bytes.copyOf(minOf(it, bytes.size))
                dieAfter = null
                throw Killed()
            }
            files[name] = truncateTo?.let { bytes.copyOf(it) } ?: bytes
            return true
        }

        override fun read(name: String): InputStream {
            if (!readable) throw IOException("no se puede leer")
            return ByteArrayInputStream(files.getValue(name))
        }

        override fun delete(name: String) {
            files -= name
        }
    }

    private val dir: File = Files.createTempDirectory("voz").toFile()
    private val legacy: File = Files.createTempDirectory("voz-antes").toFile()
    private val vault = FakeFolder()
    private var chosen: RecordingsFolder? = vault
    private var free = Long.MAX_VALUE
    private var now = LocalDateTime.of(2026, 12, 24, 1, 57, 0)
    private var onEncode: () -> Unit = {}

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
        legacy.deleteRecursively()
    }

    /** Otro proceso: no sabe qué estaba grabando el anterior. */
    private fun process(open: OpenRecordings = OpenRecordings()) = LocalRecordings(
        dir = dir,
        open = open,
        folder = { chosen },
        encode = { samples, out ->
            out.writeText("a medias")
            onEncode()
            out.writeBytes(encoded(samples))
        },
        legacyDir = legacy,
        freeBytes = { free },
        now = { now },
    )

    /** Un "m4a" del que se ve qué muestras lleva. */
    private fun encoded(samples: ShortArray) = "m4a:${samples.joinToString(",")}".toByteArray()

    private fun left() = dir.list().orEmpty().sorted()

    private fun samples(vararg values: Int) = ShortArray(values.size) { values[it].toShort() }

    /** Graba [values] y ahí muere el proceso; lo último se escribió en [at]. */
    private fun cutAfter(vararg values: Int, at: LocalDateTime = now): File {
        val before = left()
        val recording = process().start()
        assertTrue(recording.append(samples(*values), values.size))
        val file = File(dir, (left() - before.toSet()).single())
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return file
    }

    @Test
    fun `al guardar, el audio llega entero con la hora en que se detuvo y no queda nada en la app`() {
        val recording = process().start()
        assertTrue(recording.append(samples(1, -2, 3, 99), 3))
        assertTrue(recording.append(samples(Short.MAX_VALUE.toInt(), Short.MIN_VALUE.toInt()), 2))
        now = now.plusSeconds(65)
        assertEquals("2026-12-24-015805.m4a", recording.save(samples(1, -2, 3, 32767, -32768)))
        assertContentEquals(encoded(samples(1, -2, 3, 32767, -32768)), vault.files["2026-12-24-015805.m4a"])
        assertEquals(emptyList(), left())
        assertEquals(Rescue(), process().rescue())
    }

    @Test
    fun `si el proceso muere grabando, se rescata con la hora del corte`() {
        cutAfter(1, -2, 32767, -32768, at = now.plusSeconds(30))
        now = now.plusDays(1)
        assertEquals(Rescue(cut = listOf("2026-12-24-015730.m4a")), process().rescue())
        assertContentEquals(encoded(samples(1, -2, 32767, -32768)), vault.files["2026-12-24-015730.m4a"])
        assertEquals(emptyList(), left())
    }

    @Test
    fun `un archivo cortado a mitad de una muestra pierde solo esa`() {
        val file = cutAfter(1, 2, 3)
        file.appendBytes(byteArrayOf(7))
        assertEquals(1, process().rescue().cut.size)
        assertContentEquals(encoded(samples(1, 2, 3)), vault.files.values.single())
    }

    @Test
    fun `si murió antes de grabar algo no deja un audio vacío`() {
        process().start()
        cutAfter(1).writeBytes(byteArrayOf(5))
        assertEquals(Rescue(), process().rescue())
        assertTrue(vault.files.isEmpty())
        assertEquals(emptyList(), left())
    }

    @Test
    fun `dos rescates seguidos no repiten el audio`() {
        cutAfter(1, 2)
        cutAfter(3, 4)
        val next = process()
        assertEquals(listOf("2026-12-24-015700.m4a", "2026-12-24-015700-2.m4a"), next.rescue().cut.sortedByDescending { it })
        assertEquals(Rescue(), next.rescue())
        assertEquals(Rescue(), process().rescue())
        assertEquals(2, vault.files.size)
    }

    @Test
    fun `un rescate a la vez que otro no toca lo que el primero tiene entre manos`() {
        cutAfter(1, 2)
        val open = OpenRecordings()
        var second: Rescue? = null
        onEncode = {
            onEncode = {}
            second = process(open).rescue()
        }
        assertEquals(1, process(open).rescue().cut.size)
        assertEquals(Rescue(), second)
        assertEquals(1, vault.files.size)
    }

    @Test
    fun `un rescate no toca lo que se está grabando ni guardando en el mismo proceso`() {
        val open = OpenRecordings()
        val recording = process(open).start()
        recording.append(samples(1), 1)
        assertEquals(Rescue(), process(open).rescue())
        recording.append(samples(2), 1)
        onEncode = {
            onEncode = {}
            assertEquals(Rescue(), process(open).rescue())
        }
        recording.save(samples(1, 2))
        assertContentEquals(encoded(samples(1, 2)), vault.files.values.single())
        assertEquals(emptyList(), left())
    }

    @Test
    fun `si muere codificando al rescatar, el siguiente lo termina`() {
        cutAfter(1, 2)
        onEncode = { throw Killed() }
        assertFailsWith<Killed> { process().rescue() }
        assertTrue(vault.files.isEmpty())
        onEncode = {}
        process().rescue()
        assertContentEquals(encoded(samples(1, 2)), vault.files["2026-12-24-015700.m4a"])
        assertEquals(emptyList(), left())
    }

    @Test
    fun `si muere copiando al vault, el siguiente reemplaza ese pedazo y no deja dos`() {
        for (copied in listOf(0, 5, 1000)) {
            vault.files.clear()
            cutAfter(1, 2)
            vault.dieAfter = copied
            assertFailsWith<Killed> { process().rescue() }
            assertTrue(left().isNotEmpty())
            process().rescue()
            assertEquals(listOf("2026-12-24-015700.m4a"), vault.files.keys.toList(), "copiados: $copied")
            assertContentEquals(encoded(samples(1, 2)), vault.files.values.single())
            assertEquals(emptyList(), left())
        }
    }

    @Test
    fun `si muere guardando después de detener, se rescata entero`() {
        val recording = process().start()
        recording.append(samples(1, 2), 2)
        now = now.plusSeconds(9)
        onEncode = { throw Killed() }
        assertFailsWith<Killed> { recording.save(samples(1, 2)) }
        onEncode = {}
        process().rescue()
        assertContentEquals(encoded(samples(1, 2)), vault.files["2026-12-24-015709.m4a"])
        assertEquals(emptyList(), left())
    }

    @Test
    fun `no pisa ni borra un audio ajeno con el mismo nombre`() {
        val other = "otro audio".toByteArray()
        vault.files["2026-12-24-015700.M4A"] = other
        cutAfter(1)
        assertEquals(listOf("2026-12-24-015700-2.m4a"), process().rescue().cut)
        assertContentEquals(other, vault.files["2026-12-24-015700.M4A"])
    }

    @Test
    fun `sin vault el temporal se queda, y pasa cuando lo hay`() {
        val recording = process().start()
        recording.append(samples(1, 2), 2)
        vault.fail = SecurityException("sin permiso")
        val error = assertFailsWith<IOException> { recording.save(samples(1, 2)) }
        assertEquals("sin permiso. El audio quedó en la app y pasará a recordings/ al volver a abrirla", error.message)
        assertEquals(listOf("2026-12-24-015700.m4a", "2026-12-24-015700.pcm"), left())

        // Dos veces más sin vault: sigue ahí, una sola vez.
        repeat(2) { assertNotNull(process().rescue().error) }
        chosen = null
        assertEquals(Rescue(), process().rescue())
        assertEquals(2, left().size)

        chosen = vault
        vault.fail = null
        assertEquals(Rescue(waiting = 1), process().rescue())
        assertEquals(1, vault.files.size)
        assertEquals(emptyList(), left())
    }

    @Test
    fun `si la copia al vault no quedó entera, el audio sigue en la app`() {
        val recording = process().start()
        recording.append(samples(1, 2), 2)
        vault.truncateTo = 3
        val error = assertFailsWith<IOException> { recording.save(samples(1, 2)) }
        assertTrue("no quedó entero" in error.message!!, error.message)
        assertTrue(vault.files.isEmpty())
        vault.truncateTo = null
        assertEquals(1, process().rescue().waiting)
        assertContentEquals(encoded(samples(1, 2)), vault.files.values.single())
    }

    @Test
    fun `un vault que no deja leer lo escrito no repite el audio`() {
        vault.readable = false
        val recording = process().start()
        recording.append(samples(1), 1)
        recording.save(samples(1))
        assertEquals(1, vault.files.size)
        assertEquals(emptyList(), left())
    }

    @Test
    fun `con el disco casi lleno deja de copiar, deja sitio al m4a y guarda todo`() {
        val recording = process().start()
        free = LocalRecordings.RESERVE + 4
        assertTrue(recording.append(samples(1, 2), 2))
        free = LocalRecordings.RESERVE
        assertFalse(recording.append(samples(3, 4), 2))
        // Aunque vuelva a haber sitio: seguir dejaría un hueco en medio.
        free = Long.MAX_VALUE
        assertFalse(recording.append(samples(5, 6), 2))
        assertEquals(4, File(dir, left().single()).length())
        recording.save(samples(1, 2, 3, 4, 5, 6))
        assertContentEquals(encoded(samples(1, 2, 3, 4, 5, 6)), vault.files.values.single())
        assertEquals(emptyList(), left())
    }

    @Test
    fun `con el disco lleno y el proceso muerto se rescata el principio`() {
        val recording = process().start()
        recording.append(samples(1, 2), 2)
        free = 0
        recording.append(samples(3), 1)
        process().rescue()
        assertContentEquals(encoded(samples(1, 2)), vault.files.values.single())
    }

    @Test
    fun `si no cabe ni el m4a, el temporal se queda para cuando quepa`() {
        onEncode = { throw IOException("no queda espacio") }
        val whole = process().start()
        whole.append(samples(1, 2), 2)
        val kept = assertFailsWith<IOException> { whole.save(samples(1, 2)) }
        assertEquals("no queda espacio. El audio quedó en la app y pasará a recordings/ al volver a abrirla", kept.message)

        // Aquí la copia se había cortado, pero ya cabe entera: se completa.
        now = now.plusSeconds(5)
        val part = process().start()
        part.append(samples(3), 1)
        free = 0
        part.append(samples(4), 1)
        assertFailsWith<IOException> { part.save(samples(3, 4)) }
        assertEquals(listOf("2026-12-24-015700.pcm", "2026-12-24-015705.pcm"), left())

        onEncode = {}
        assertEquals(Rescue(waiting = 2), process().rescue())
        assertContentEquals(encoded(samples(1, 2)), vault.files["2026-12-24-015700.m4a"])
        assertContentEquals(encoded(samples(3, 4)), vault.files["2026-12-24-015705.m4a"])
    }

    @Test
    fun `si no cabe nada más, sigue en memoria y pasa entera al volver con espacio`() {
        val open = OpenRecordings()
        // Sin carpeta donde escribir: como un disco lleno desde el principio.
        dir.deleteRecursively()
        dir.writeText("")
        val recording = process(open).start()
        assertFalse(recording.append(samples(1), 1))
        val error = assertFailsWith<IOException> { recording.save(samples(1, 2)) }
        assertTrue("libera espacio y vuelve a la app sin cerrarla" in error.message!!, error.message)
        assertNotNull(process(open).rescue().error)

        dir.delete()
        assertEquals(Rescue(waiting = 1), process(open).rescue())
        assertContentEquals(encoded(samples(1, 2)), vault.files["2026-12-24-015700.m4a"])
        assertEquals(Rescue(), process(open).rescue())
    }

    @Test
    fun `si una falla, las demás se rescatan`() {
        cutAfter(1)
        cutAfter(2, at = now.plusSeconds(1))
        var calls = 0
        onEncode = { if (calls++ == 0) throw IOException("dañado") }
        val first = process().rescue()
        assertEquals("dañado", first.error?.message)
        assertEquals(1, first.cut.size)
        assertNull(process().rescue().error)
        assertEquals(2, vault.files.size)
    }

    @Test
    fun `descartar no deja nada que rescatar`() {
        val recording = process().start()
        recording.append(samples(1), 1)
        recording.discard()
        assertEquals(emptyList(), left())
        assertEquals(Rescue(), process().rescue())
    }

    @Test
    fun `si el micrófono falla, lo grabado se rescata en el mismo proceso`() {
        val open = OpenRecordings()
        val empty = process(open).start()
        assertFalse(empty.keep())
        assertEquals(emptyList(), left())
        val recording = process(open).start()
        recording.append(samples(1, 2), 2)
        assertTrue(recording.keep())
        assertEquals(1, process(open).rescue().cut.size)
        assertContentEquals(encoded(samples(1, 2)), vault.files.values.single())
    }

    @Test
    fun `los audios que esperaban desde una versión anterior también pasan`() {
        File(legacy, "2026-11-01-093005.m4a").writeText("viejo")
        dir.mkdirs()
        File(dir, "2026-11-02-093005.m4a").writeText("menos viejo")
        assertEquals(Rescue(waiting = 2), process().rescue())
        assertEquals(setOf("2026-11-01-093005.m4a", "2026-11-02-093005.m4a"), vault.files.keys)
        assertEquals(emptyList(), left())
        assertEquals(emptyList(), legacy.list().orEmpty().toList())
    }

    @Test
    fun `si no se puede escribir en la app, se graba igual`() {
        dir.deleteRecursively()
        dir.writeText("esto no es una carpeta")
        val recording = process().start()
        assertFalse(recording.append(samples(1), 1))
        recording.discard()
    }
}
