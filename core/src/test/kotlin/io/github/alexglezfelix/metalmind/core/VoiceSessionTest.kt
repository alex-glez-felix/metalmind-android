package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class VoiceSessionTest {
    private class FakeTranscriber(private val result: (FloatArray) -> String?) : Transcriber {
        var calls = 0
        var cancels = 0
        var onTranscribe: () -> Unit = {}

        override fun transcribe(samples: FloatArray, onProgress: (Int) -> Unit): String? {
            calls++
            onProgress(50)
            onTranscribe()
            onProgress(100)
            return result(samples)
        }

        override fun cancel() {
            cancels++
        }
    }

    /** Las grabaciones: guarda en memoria, con los nombres de la app. */
    private class FakeSink(private val fail: String? = null, private val room: Int = Int.MAX_VALUE) : AudioSink {
        val saved = mutableListOf<Pair<String, ShortArray>>()

        /** Lo que se escribió a disco de cada grabación, y cómo se cerró. */
        val written = mutableListOf<MutableList<Short>>()
        val closed = mutableListOf<String>()

        /** Corre al empezar a guardar. */
        var onSave: () -> Unit = {}

        override fun start() = object : AudioSink.Recording {
            val copy = mutableListOf<Short>().also { written += it }

            override fun append(samples: ShortArray, count: Int): Boolean {
                if (copy.size + count > room) return false
                copy += samples.take(count)
                return true
            }

            override fun save(samples: ShortArray): String {
                closed += "save"
                onSave()
                fail?.let { throw IOException(it) }
                val name = AudioRecordings.fileName(LocalDateTime.of(2026, 11, 3, 9, 15, 0), saved.map { it.first })
                saved += name to samples
                return name
            }

            override fun discard() {
                closed += "discard"
            }

            override fun keep(): Boolean {
                closed += "keep"
                return copy.isNotEmpty()
            }
        }
    }

    private val sink = FakeSink()

    /** Lo que [VoiceSession] contó al salir de la app: el audio y el error. */
    private val left = mutableListOf<Pair<String?, String?>>()

    private fun TestScope.session(
        chunks: List<ShortArray>,
        transcriber: Transcriber,
        whisper: Boolean = true,
        sink: AudioSink = this@VoiceSessionTest.sink,
        scope: CoroutineScope = this,
        afterRead: (VoiceSession, Int) -> Unit,
    ): VoiceSession {
        lateinit var session: VoiceSession
        session = VoiceSession(
            scope = scope,
            newRecorder = { VoiceRecorder(FakePcmSource(chunks) { afterRead(session, it) }) },
            transcriber = transcriber,
            sink = sink,
            transcribe = { whisper },
            onLeft = { audio, error -> left += audio to error },
            io = StandardTestDispatcher(testScheduler),
        )
        return session
    }

    /** Whisper sin modelo: transcribir falla, como en la app. */
    private val noModel = FakeTranscriber { throw IOException("no hay modelo") }

    @Test
    fun `grabar, detener y recibir el texto limpio con el audio`() = runTest {
        val transcriber = FakeTranscriber { " Comprar pan.\n[Música]" }
        val seen = mutableListOf<VoiceState>()
        val session = session(List(20) { FakePcmSource.tone() }, transcriber) { s, read ->
            seen += s.state.value
            if (read == 20) s.stop()
        }
        session.start()
        assertIs<VoiceState.Recording>(session.state.value)
        advanceUntilIdle()
        val done = assertIs<VoiceState.Done>(session.state.value)
        assertEquals("Comprar pan.", done.text)
        // El audio se guardó antes de transcribir, y el texto lo enlaza.
        assertEquals("2026-11-03-091500.m4a", done.audio)
        assertEquals(2 * VoiceRecorder.SAMPLE_RATE, sink.saved.single().second.size)
        assertEquals(2, done.audioSeconds)
        // El contador avanza mientras se graba.
        assertEquals(1, (seen.last() as VoiceState.Recording).seconds)
        session.dismiss()
        assertEquals(VoiceState.Idle, session.state.value)
    }

    @Test
    fun `la pausa se ve en el estado`() = runTest {
        val states = mutableListOf<VoiceState>()
        val session = session(List(3) { FakePcmSource.tone() }, FakeTranscriber { "hola" }) { s, read ->
            if (read == 1) {
                s.pause()
                states += s.state.value
                s.resume()
                states += s.state.value
            }
            if (read == 3) s.stop()
        }
        session.start()
        advanceUntilIdle()
        assertEquals(listOf(true, false), states.map { (it as VoiceState.Recording).paused })
        assertIs<VoiceState.Done>(session.state.value)
    }

    @Test
    fun `el silencio no llega a whisper pero el audio se guarda`() = runTest {
        val transcriber = FakeTranscriber { "Subtítulos realizados por la comunidad de Amara.org" }
        val session = session(List(5) { ShortArray(1600) }, transcriber) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.NothingHeard("2026-11-03-091500.m4a"), session.state.value)
        assertEquals(0, transcriber.calls)
        assertEquals(1, sink.saved.size)
    }

    @Test
    fun `con Whisper apagado graba sin modelo y deja el audio en recordings`() = runTest {
        val seen = mutableListOf<VoiceState>()
        val session = session(List(5) { FakePcmSource.tone() }, noModel, whisper = false) { s, read -> if (read == 5) s.stop() }
        session.start()
        val job = launch { session.state.collect { seen += it } }
        advanceUntilIdle()
        job.cancel()
        assertEquals(VoiceState.Saved("2026-11-03-091500.m4a"), session.state.value)
        assertEquals(0, noModel.calls)
        assertEquals(5 * 1600, sink.saved.single().second.size)
        assertTrue(VoiceState.Saving in seen)
    }

    @Test
    fun `con Whisper apagado también se guarda el silencio`() = runTest {
        val session = session(List(5) { ShortArray(1600) }, noModel, whisper = false) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Saved("2026-11-03-091500.m4a"), session.state.value)
    }

    @Test
    fun `si falla la transcripción el audio queda y se avisa`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, noModel) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Failed("no hay modelo", audio = "2026-11-03-091500.m4a"), session.state.value)
        assertEquals(1, sink.saved.size)
    }

    @Test
    fun `si no se puede guardar el audio lo dice, y con Whisper el texto llega igual`() = runTest {
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        val off = session(List(3) { FakePcmSource.tone() }, noModel, whisper = false, sink = broken) { s, read ->
            if (read == 3) s.stop()
        }
        off.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Failed("no se pudo crear recordings/"), off.state.value)

        val on = session(List(3) { FakePcmSource.tone() }, FakeTranscriber { "hola" }, sink = broken) { s, read ->
            if (read == 3) s.stop()
        }
        on.start()
        advanceUntilIdle()
        val done = assertIs<VoiceState.Done>(on.state.value)
        assertEquals("hola", done.text)
        assertEquals(null, done.audio)
        assertEquals("no se pudo crear recordings/", done.audioError)
    }

    @Test
    fun `con silencio avisa si no se pudo guardar el audio`() = runTest {
        val transcriber = FakeTranscriber { "hola" }
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        val session = session(List(5) { ShortArray(1600) }, transcriber, sink = broken) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.NothingHeard(null, audioError = "no se pudo crear recordings/"), session.state.value)
        assertEquals(0, transcriber.calls)
    }

    @Test
    fun `si whisper no reconoce nada avisa si no se pudo guardar el audio`() = runTest {
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        val session = session(List(5) { FakePcmSource.tone() }, FakeTranscriber { "[Música]" }, sink = broken) { s, read ->
            if (read == 5) s.stop()
        }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.NothingHeard(null, audioError = "no se pudo crear recordings/"), session.state.value)
    }

    @Test
    fun `No transcribir avisa si no se pudo guardar el audio`() = runTest {
        val transcriber = FakeTranscriber { "hola" }
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        lateinit var session: VoiceSession
        var afterCancel: VoiceState? = null
        transcriber.onTranscribe = {
            session.cancel()
            afterCancel = session.state.value
        }
        session = session(List(5) { FakePcmSource.tone() }, transcriber, sink = broken) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        // Se avisa al tocar el botón, y lo que termine después no lo borra.
        assertEquals(VoiceState.Failed("no se pudo crear recordings/"), afterCancel)
        assertEquals(VoiceState.Failed("no se pudo crear recordings/"), session.state.value)
        assertEquals(1, transcriber.cancels)
    }

    @Test
    fun `cancelar mientras se guarda avisa si no se pudo guardar el audio`() = runTest {
        for (whisper in listOf(true, false)) {
            lateinit var session: VoiceSession
            val broken = FakeSink(fail = "no se pudo crear recordings/").apply { onSave = { session.cancel() } }
            session = session(List(3) { FakePcmSource.tone() }, FakeTranscriber { "hola" }, whisper, broken) { s, read ->
                if (read == 3) s.stop()
            }
            session.start()
            advanceUntilIdle()
            assertEquals(VoiceState.Failed("no se pudo crear recordings/"), session.state.value)
        }
    }

    @Test
    fun `descartar después de un fallo al guardar no repite el aviso`() = runTest {
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        var discard = false
        val session = session(List(5) { FakePcmSource.tone() }, FakeTranscriber { "hola" }, sink = broken) { s, read ->
            if (read == 5) s.stop()
            if (discard && read == 2) s.cancel()
        }
        session.start()
        advanceUntilIdle()
        assertEquals("no se pudo crear recordings/", assertIs<VoiceState.Done>(session.state.value).audioError)
        session.dismiss()

        discard = true
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Idle, session.state.value)
    }

    @Test
    fun `dos grabaciones en el mismo segundo no se pisan`() = runTest {
        repeat(2) {
            val session = session(List(2) { FakePcmSource.tone() }, noModel, whisper = false) { s, read -> if (read == 2) s.stop() }
            session.start()
            advanceUntilIdle()
        }
        assertEquals(listOf("2026-11-03-091500.m4a", "2026-11-03-091500-2.m4a"), sink.saved.map { it.first })
    }

    @Test
    fun `si whisper no reconoce nada no hay texto`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, FakeTranscriber { "[Música]" }) { s, read ->
            if (read == 5) s.stop()
        }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.NothingHeard("2026-11-03-091500.m4a"), session.state.value)
    }

    @Test
    fun `descartar mientras se graba no deja audio`() = runTest {
        for (whisper in listOf(true, false)) {
            val transcriber = FakeTranscriber { "hola" }
            val session = session(List(5) { FakePcmSource.tone() }, transcriber, whisper) { s, read -> if (read == 2) s.cancel() }
            session.start()
            advanceUntilIdle()
            assertEquals(VoiceState.Idle, session.state.value)
            assertEquals(0, transcriber.calls)
        }
        assertTrue(sink.saved.isEmpty())
    }

    @Test
    fun `cancelar mientras transcribe corta whisper y el audio se queda`() = runTest {
        val transcriber = FakeTranscriber { "hola" }
        lateinit var session: VoiceSession
        transcriber.onTranscribe = { session.cancel() }
        session = session(List(5) { FakePcmSource.tone() }, transcriber) { s, read -> if (read == 5) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Saved("2026-11-03-091500.m4a"), session.state.value)
        assertEquals(1, transcriber.cancels)
        assertEquals(1, sink.saved.size)
    }

    @Test
    fun `cancelar mientras se guarda el audio no lo pierde`() = runTest {
        lateinit var session: VoiceSession
        sink.onSave = { session.cancel() }
        session = session(List(3) { FakePcmSource.tone() }, FakeTranscriber { "hola" }) { s, read ->
            if (read == 3) s.stop()
        }
        session.start()
        advanceUntilIdle()
        assertEquals(VoiceState.Saved("2026-11-03-091500.m4a"), session.state.value)
    }

    @Test
    fun `salir grabando guarda lo grabado, no transcribe y lo cuenta`() = runTest {
        for (whisper in listOf(true, false)) {
            sink.saved.clear()
            left.clear()
            val transcriber = FakeTranscriber { "hola" }
            val session = session(List(5) { FakePcmSource.tone() }, transcriber, whisper) { s, read -> if (read == 3) s.leave() }
            session.start()
            advanceUntilIdle()
            assertEquals(3 * 1600, sink.saved.single().second.size)
            assertEquals(listOf<Pair<String?, String?>>("2026-11-03-091500.m4a" to null), left)
            assertEquals(0, transcriber.calls)
            // El aviso va por onLeft: el estado no lo repite.
            assertEquals(VoiceState.Idle, session.state.value)
        }
    }

    @Test
    fun `salir en pausa guarda lo grabado hasta la pausa`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, noModel) { s, read ->
            if (read == 2) {
                s.pause()
                assertTrue(assertIs<VoiceState.Recording>(s.state.value).paused)
                s.leave()
            }
        }
        session.start()
        advanceUntilIdle()
        assertEquals(2 * 1600, sink.saved.single().second.size)
        assertEquals("2026-11-03-091500.m4a", left.single().first)
    }

    @Test
    fun `salir antes de la primera lectura no deja un audio vacío`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, noModel) { _, _ -> }
        session.start()
        session.leave()
        advanceUntilIdle()
        assertTrue(sink.saved.isEmpty())
        assertTrue(left.isEmpty())
        assertEquals(VoiceState.Idle, session.state.value)
    }

    @Test
    fun `salir grabando sin poder escribir en el vault cuenta el error`() = runTest {
        val broken = FakeSink(fail = "no se pudo crear recordings/")
        val session = session(List(5) { FakePcmSource.tone() }, noModel, sink = broken) { s, read -> if (read == 3) s.leave() }
        session.start()
        advanceUntilIdle()
        assertEquals(listOf<Pair<String?, String?>>(null to "no se pudo crear recordings/"), left)
        assertEquals(VoiceState.Idle, session.state.value)
    }

    @Test
    fun `destruir la pantalla después de salir no pierde lo grabado`() = runTest {
        // Lo que pasa con Atrás: leave, cancel y el scope de la composición cancelado.
        val composition = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val session = session(List(5) { FakePcmSource.tone() }, noModel, scope = composition) { s, read ->
            if (read == 3) {
                s.leave()
                s.cancel()
                composition.coroutineContext[Job]!!.cancel()
            }
        }
        session.start()
        advanceUntilIdle()
        assertEquals(3 * 1600, sink.saved.single().second.size)
        assertEquals("2026-11-03-091500.m4a", left.single().first)
    }

    @Test
    fun `salir mientras se guarda no transcribe y lo cuenta`() = runTest {
        val transcriber = FakeTranscriber { "hola" }
        lateinit var session: VoiceSession
        sink.onSave = { session.leave() }
        session = session(List(3) { FakePcmSource.tone() }, transcriber) { s, read -> if (read == 3) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals(0, transcriber.calls)
        assertEquals("2026-11-03-091500.m4a", left.single().first)
    }

    @Test
    fun `salir mientras transcribe no corta whisper`() = runTest {
        val transcriber = FakeTranscriber { "hola" }
        lateinit var session: VoiceSession
        transcriber.onTranscribe = { session.leave() }
        session = session(List(3) { FakePcmSource.tone() }, transcriber) { s, read -> if (read == 3) s.stop() }
        session.start()
        advanceUntilIdle()
        assertEquals("hola", assertIs<VoiceState.Done>(session.state.value).text)
        assertTrue(left.isEmpty())
    }

    @Test
    fun `salir después de descartar no guarda nada`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, noModel) { s, read ->
            if (read == 2) {
                s.cancel()
                s.leave()
            }
        }
        session.start()
        advanceUntilIdle()
        assertTrue(sink.saved.isEmpty())
        assertTrue(left.isEmpty())
    }

    @Test
    fun `si el micrófono no se puede abrir lo dice en vez de cerrar la app`() = runTest {
        val session = VoiceSession(
            scope = this,
            newRecorder = { throw IOException("no se pudo abrir el micrófono") },
            transcriber = FakeTranscriber { "hola" },
            sink = sink,
            io = StandardTestDispatcher(testScheduler),
        )
        session.start()
        assertEquals(VoiceState.Failed("no se pudo abrir el micrófono"), session.state.value)
        session.dismiss()
        assertEquals(VoiceState.Idle, session.state.value)
    }

    @Test
    fun `lo grabado se escribe a disco mientras se graba`() = runTest {
        val chunks = List(4) { FakePcmSource.tone(mark = it.toShort()) }
        var midway = 0
        val session = session(chunks, noModel, whisper = false) { s, read ->
            // Al leer el tercero, los dos primeros ya están escritos.
            if (read == 3) midway = sink.written.single().size
            if (read == 4) s.stop()
        }
        session.start()
        advanceUntilIdle()
        assertEquals(2 * 1600, midway)
        assertEquals(sink.saved.single().second.toList(), sink.written.single())
        assertEquals(listOf("save"), sink.closed)
    }

    @Test
    fun `con el disco lleno sigue grabando y lo muestra`() = runTest {
        val full = FakeSink(room = 2 * 1600)
        val seen = mutableListOf<Boolean>()
        val session = session(List(5) { FakePcmSource.tone() }, noModel, whisper = false, sink = full) { s, read ->
            seen += assertIs<VoiceState.Recording>(s.state.value).backedUp
            if (read == 5) s.stop()
        }
        session.start()
        advanceUntilIdle()
        // Cada lectura ve cómo quedó la anterior.
        assertEquals(listOf(true, true, true, false, false), seen)
        assertEquals(5 * 1600, full.saved.single().second.size)
    }

    @Test
    fun `descartar borra lo escrito a disco`() = runTest {
        val session = session(List(5) { FakePcmSource.tone() }, noModel) { s, read -> if (read == 2) s.cancel() }
        session.start()
        advanceUntilIdle()
        assertEquals(listOf("discard"), sink.closed)
    }

    @Test
    fun `si el micrófono falla a mitad, lo grabado se queda para rescatarlo`() = runTest {
        for ((reads, message) in listOf(2 to "el micrófono falló (-3). Lo grabado pasará a recordings/ al volver a abrir la app", 0 to "el micrófono falló (-3)")) {
            var read = 0
            val source = object : PcmSource {
                override fun start() {}
                override fun read(buffer: ShortArray) = if (read++ < reads) buffer.size else -3
                override fun stop() {}
                override fun release() {}
            }
            val session = VoiceSession(
                scope = this,
                newRecorder = { VoiceRecorder(source) },
                transcriber = noModel,
                sink = sink,
                io = StandardTestDispatcher(testScheduler),
            )
            session.start()
            advanceUntilIdle()
            assertEquals(VoiceState.Failed(message), session.state.value)
            assertEquals("keep", sink.closed.last())
        }
        assertTrue(sink.saved.isEmpty())
    }

    @Test
    fun `no empieza otra mientras hay una en curso`() = runTest {
        var recorders = 0
        lateinit var session: VoiceSession
        session = VoiceSession(
            scope = this,
            newRecorder = {
                recorders++
                VoiceRecorder(FakePcmSource(List(3) { FakePcmSource.tone() }) { if (it == 3) session.stop() })
            },
            transcriber = FakeTranscriber { "hola" },
            sink = sink,
            io = StandardTestDispatcher(testScheduler),
        )
        session.start()
        session.start()
        advanceUntilIdle()
        assertEquals(1, recorders)
        assertTrue(session.state.value is VoiceState.Done)
    }

    @Test
    fun `mide cuánto tarda la transcripción y cuánto audio era`() = runTest {
        var now = 1_000L
        val transcriber = FakeTranscriber { "hola" }
        val seen = mutableListOf<VoiceState>()
        lateinit var session: VoiceSession
        transcriber.onTranscribe = {
            seen += session.state.value
            now += 9_500
        }
        session = VoiceSession(
            scope = this,
            newRecorder = { VoiceRecorder(FakePcmSource(List(30) { FakePcmSource.tone() }) { if (it == 30) session.stop() }) },
            transcriber = transcriber,
            sink = sink,
            io = StandardTestDispatcher(testScheduler),
            clock = { now },
        )
        session.start()
        advanceUntilIdle()
        val done = assertIs<VoiceState.Done>(session.state.value)
        // Solo lo que tarda whisper, no la grabación.
        assertEquals(9_500, done.millis)
        assertEquals(3, done.audioSeconds)
        assertEquals(VoiceState.Transcribing(50, audioSeconds = 3), seen.single())
    }
}
