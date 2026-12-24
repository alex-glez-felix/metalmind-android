package io.github.alexglezfelix.metalmind

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import io.github.alexglezfelix.metalmind.core.VoiceRecorder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pasa lo grabado a AAC en un `.m4a`, con el códec del sistema: 32 kbit/s,
 * unos 240 KB por minuto (el PCM ocupa 1.9 MB).
 */
object M4aEncoder {
    private const val RATE = VoiceRecorder.SAMPLE_RATE
    private const val BIT_RATE = 32_000
    private const val TIMEOUT_US = 10_000L

    /** Las muestras de cada trama de AAC-LC. */
    private const val FRAME = 1024

    /** Codifica [samples] en [out]. Si el archivo no quedó entero (disco lleno), lanza una excepción. */
    fun encode(samples: ShortArray, out: File) {
        write(samples, out)
        check(samples, out)
    }

    private fun write(samples: ShortArray, out: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var offset = 0
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!
                        buffer.clear()
                        val count = minOf(buffer.remaining() / 2, samples.size - offset)
                        val time = offset * 1_000_000L / RATE
                        if (count <= 0) {
                            codec.queueInputBuffer(index, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(samples, offset, count)
                            codec.queueInputBuffer(index, 0, count * 2, time, 0)
                            offset += count
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (index >= 0) {
                    val buffer = codec.getOutputBuffer(index)!!
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0 && track >= 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            // Aquí se escribe el índice: si falla, el archivo no se puede abrir.
            muxer.stop()
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { muxer.release() }
        }
    }

    /**
     * Lee [out] entero. El muxer escribe desde otro hilo y no siempre avisa si
     * el disco se llena, y de este archivo depende borrar lo grabado.
     */
    private fun check(samples: ShortArray, out: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(out.path)
            if (extractor.trackCount != 1) throw IOException("el audio no quedó entero")
            extractor.selectTrack(0)
            val buffer = ByteBuffer.allocate(64 * 1024)
            var frames = 0L
            while (extractor.readSampleData(buffer, 0) > 0) {
                frames++
                extractor.advance()
            }
            // Medio segundo de margen: hay códecs que no rellenan el final.
            if (frames == 0L || frames * FRAME < samples.size - RATE / 2) throw IOException("el audio no quedó entero")
        } finally {
            extractor.release()
        }
    }
}
