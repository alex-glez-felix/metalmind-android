package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptTest {
    @Test
    fun `junta los segmentos en un párrafo`() {
        assertEquals(
            "Comprar leche y pan. Llamar al dentista el lunes.",
            Transcript.clean(" Comprar leche y pan.\n  Llamar al dentista   el lunes.\n"),
        )
    }

    @Test
    fun `quita lo que no es habla`() {
        assertEquals(
            "Hola. Adiós.",
            Transcript.clean("[Música]\n Hola.\n(risas)\n[BLANK_AUDIO]\n♪ ♪\n Adiós.\n*aplausos*"),
        )
    }

    @Test
    fun `quita las frases que whisper inventa con silencio`() {
        assertEquals("", Transcript.clean(" Subtítulos realizados por la comunidad de Amara.org"))
        assertEquals("Idea: app de notas.", Transcript.clean(" Idea: app de notas.\n Subtitulado por la comunidad"))
    }

    @Test
    fun `deja el inglés mezclado y los paréntesis dentro de una frase`() {
        assertEquals(
            "Revisar el pull request (el de whisper) antes del deploy.",
            Transcript.clean(" Revisar el pull request (el de whisper) antes del deploy."),
        )
    }

    @Test
    fun `en un campo vacío queda solo el texto`() {
        assertEquals(Transcript.Inserted("Hola.", 5), Transcript.between(null, null, "Hola."))
    }

    @Test
    fun `se separa de las palabras de los lados`() {
        assertEquals(Transcript.Inserted(" hola", 5), Transcript.between(':', null, "hola"))
        assertEquals(Transcript.Inserted(" hola ", 5), Transcript.between('s', 'd', "hola"))
        assertEquals(Transcript.Inserted("hola", 4), Transcript.between(' ', ' ', "hola"))
        assertEquals(Transcript.Inserted("hola", 4), Transcript.between('\n', '\n', "hola"))
    }
}
